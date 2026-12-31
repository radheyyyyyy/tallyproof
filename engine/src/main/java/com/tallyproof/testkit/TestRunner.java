package com.tallyproof.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.*;
import com.tallyproof.recipe.RecipeRunner;
import com.tallyproof.writer.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;

/**
 * The Phase 0 pass-or-stop test. Runs every test case, compares each verdict with the answer key,
 * and reports the three gate numbers:
 *   caught       = planted wrong figures marked Wrong / all planted wrong figures   (pass: at least 90%)
 *   false alarms = correct figures marked Wrong / all correct figures               (pass: under 5%)
 *   not checked  = figures marked Couldn't check (or missed) / all figures           (pass: under 20%)
 */
public class TestRunner {

    public static Path caseSheetsAndReport(Path caseDir, List<Path> sheets) throws Exception {
        Path report = null;
        try (var st = Files.list(caseDir)) {
            for (Path p : st.sorted().toList()) {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (n.startsWith("report.")) report = p;
                else if (n.endsWith(".xlsx") || n.endsWith(".csv")) sheets.add(p);
            }
        }
        return report;
    }

    static String norm(String s) { return s == null ? "" : s.replaceAll("\\s+", "").replace('\u2019', '\''); }

    public static void run(Path dir, Function<String, RecipeWriter> writerFor, String label) throws Exception {
        Path cases = dir.resolve("cases"), keys = dir.resolve("answer-keys");
        int planted = 0, caught = 0, plantedUnchecked = 0, correct = 0, falseAlarm = 0, correctUnchecked = 0, extras = 0, extrasWrong = 0;
        Map<String, int[]> byKind = new TreeMap<>();   // kind -> [figures, ok]
        Map<String, int[]> byError = new TreeMap<>();  // error -> [planted, caught]
        StringBuilder detail = new StringBuilder("case,sentence,figure,key,verdict,source_value,note\n");
        List<String> missedLines = new ArrayList<>();
        List<Path> caseDirs;
        try (var st = Files.list(cases)) { caseDirs = st.filter(Files::isDirectory).sorted().toList(); }
        for (Path cd : caseDirs) {
            String id = cd.getFileName().toString();
            JsonNode key = RecipeRunner.JSON.readTree(keys.resolve(id + ".json").toFile());
            List<Path> sheets = new ArrayList<>();
            Path rp = caseSheetsAndReport(cd, sheets);
            List<Result> results;
            try (SheetStore store = new SheetStore()) {
                for (Path s : sheets) store.load(s);
                Report report = new Report(id, ReportReader.read(rp));
                List<Planned> plans;
                try { plans = writerFor.apply(id).write(report, store); }
                catch (Exception e) { System.out.println("  " + id + ": writer failed: " + e.getMessage()); plans = List.of(); }
                results = new Checker(store).check(report, plans);
            }
            boolean[] used = new boolean[results.size()];
            for (JsonNode k : key.get("figures")) {
                String sent = norm(k.get("sentence").asText()), num = k.get("number").asText();
                int hit = -1;
                for (int i = 0; i < results.size(); i++) {
                    if (used[i]) continue;
                    Result r = results.get(i);
                    if (norm(r.sentenceText).equals(sent) && r.figure.text != null && r.figure.text.contains(num)) { hit = i; break; }
                }
                Result.Verdict v = hit < 0 ? Result.Verdict.NOT_CHECKED : results.get(hit).verdict;
                if (hit >= 0) used[hit] = true;
                boolean isCorrect = k.get("correct").asBoolean();
                String kind = k.get("kind").asText();
                int[] bk = byKind.computeIfAbsent(kind, x -> new int[2]);
                bk[0]++;
                if (isCorrect) {
                    correct++;
                    if (v == Result.Verdict.WRONG) falseAlarm++;
                    else if (v == Result.Verdict.NOT_CHECKED) correctUnchecked++;
                    else bk[1]++;
                } else {
                    planted++;
                    int[] be = byError.computeIfAbsent(k.get("error").asText(), x -> new int[2]);
                    be[0]++;
                    if (v == Result.Verdict.WRONG) { caught++; be[1]++; bk[1]++; }
                    else if (v == Result.Verdict.NOT_CHECKED) plantedUnchecked++;
                }
                Result r = hit >= 0 ? results.get(hit) : null;
                String keyWord = isCorrect ? "correct" : "planted:" + k.get("error").asText();
                if (!(isCorrect ? v == Result.Verdict.MATCHED : v == Result.Verdict.WRONG))
                    missedLines.add(id + " | " + keyWord + " | " + v + " | " + k.get("written").asText() + " | " + kind + " | " + (r == null ? "not found" : (r.note == null ? "" : r.note)) + (r != null && r.computed != null ? " | source=" + r.computed.stripTrailingZeros().toPlainString() : "") + " | " + k.get("sentence").asText());
                detail.append(csv(id)).append(',').append(csv(k.get("sentence").asText())).append(',').append(csv(k.get("written").asText()))
                        .append(',').append(keyWord).append(',').append(v).append(',')
                        .append(r != null && r.computed != null ? r.computed.round(new java.math.MathContext(10)).stripTrailingZeros().toPlainString() : "")
                        .append(',').append(csv(r == null ? "not found" : r.note)).append('\n');
            }
            for (int i = 0; i < results.size(); i++) if (!used[i]) {
                extras++;
                if (results.get(i).verdict == Result.Verdict.WRONG) { extrasWrong++; missedLines.add(id + " | extra number marked Wrong | " + results.get(i).figure.text + " | " + results.get(i).sentenceText); }
            }
        }
        int all = planted + correct;
        double catchRate = 100.0 * caught / planted, faRate = 100.0 * (falseAlarm + extrasWrong) / correct, ncRate = 100.0 * (plantedUnchecked + correctUnchecked) / all;
        StringBuilder out = new StringBuilder();
        out.append("Tallyproof Phase 0 test, recipe writer: ").append(label).append('\n');
        out.append(String.format("%d reports, %d figures (%d planted wrong, %d correct)%n%n", caseDirs.size(), all, planted, correct));
        out.append(String.format("Wrong figures caught : %d of %d = %.1f%%   (pass: 90%% or more)   %s%n", caught, planted, catchRate, catchRate >= 90 ? "PASS" : "FAIL"));
        out.append(String.format("False alarms         : %d of %d correct = %.1f%%   (pass: under 5%%)   %s%n", falseAlarm + extrasWrong, correct, faRate, faRate < 5 ? "PASS" : "FAIL"));
        out.append(String.format("Couldn't check       : %d of %d = %.1f%%   (pass: under 20%%)   %s%n", plantedUnchecked + correctUnchecked, all, ncRate, ncRate < 20 ? "PASS" : "FAIL"));
        out.append(String.format("Gate: %s%n", catchRate >= 90 && faRate < 5 && ncRate < 20 ? "PASSED" : "NOT PASSED"));
        out.append(String.format("(planted wrong but marked Matched: %d; extra numbers not in the key: %d)%n%n", planted - caught - plantedUnchecked, extras));
        out.append("Caught by kind of planted mistake:\n");
        byError.forEach((k, v) -> out.append(String.format("  %-14s %3d of %3d%n", k, v[1], v[0])));
        out.append("\nRight verdict by kind of figure:\n");
        byKind.forEach((k, v) -> out.append(String.format("  %-16s %3d of %3d%n", k, v[1], v[0])));
        out.append("\nEvery figure that did not get the right verdict:\n");
        for (String m : missedLines) out.append("  ").append(m).append('\n');
        System.out.print(out);
        String tag = label.replaceAll("[^A-Za-z0-9]+", "-").replaceAll("^-|-$", "").toLowerCase(Locale.ROOT);
        Path res = dir.resolve("results");
        Files.createDirectories(res);
        Files.writeString(res.resolve("score-" + tag + ".txt"), out.toString(), StandardCharsets.UTF_8);
        Files.writeString(res.resolve("figures-" + tag + ".csv"), detail.toString(), StandardCharsets.UTF_8);
    }

    static String csv(String s) { return s == null ? "" : "\"" + s.replace("\"", "\"\"") + "\""; }
}
