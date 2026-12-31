package com.tallyproof;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.*;
import com.tallyproof.recipe.RecipeRunner;
import com.tallyproof.testkit.*;
import com.tallyproof.writer.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class Main {
    static final String HELP = """
Tallyproof checking engine (Phase 0)

  java -jar tallyproof.jar check <report> <sheet> [<sheet>...] [--writer rules|llm|file:<recipes.json>] [--json <out.json>]
        Check one report (.txt .md .docx .pdf) against spreadsheets (.xlsx .csv).
  java -jar tallyproof.jar prompt <report> <sheet> [<sheet>...]
        Print exactly what the AI would be sent (instructions, sheet map, numbered sentences).
  java -jar tallyproof.jar gen <testDir> [--n 50] [--seed 7] [--errors 0.3]
        Make made-up test reports with planted wrong figures, and their answer keys.
  java -jar tallyproof.jar test <testDir> [--writer rules|llm|files:<folder of caseNN.json>]
        Run the pass-or-stop test and print the score.
  java -jar tallyproof.jar verify <proof.json> [--key <server public key, base64>]
        Check the signature on a downloaded Tallyproof proof.
  java -jar tallyproof.jar packs <testDir> <outFolder>
        Write one prompt file per test case, for an AI that you run some other way.
""";

    public static void main(String[] a) throws Exception {
        System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, StandardCharsets.UTF_8));
        if (a.length == 0) { System.out.print(HELP); return; }
        List<String> args = new ArrayList<>(List.of(a));
        String cmd = args.remove(0);
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i < args.size(); ) {
            if (args.get(i).startsWith("--") && i + 1 < args.size()) { opt.put(args.get(i).substring(2), args.get(i + 1)); args.remove(i); args.remove(i); }
            else i++;
        }
        switch (cmd) {
            case "check" -> check(args, opt);
            case "prompt" -> {
                try (SheetStore s = load(args.subList(1, args.size()))) {
                    Report r = new Report(args.get(0), ReportReader.read(Path.of(args.get(0))));
                    System.out.println(Prompt.RULES + "\n" + Prompt.inputs(r, s));
                }
            }
            case "gen" -> TestGen.generate(Path.of(args.get(0)), Integer.parseInt(opt.getOrDefault("n", "50")),
                    Long.parseLong(opt.getOrDefault("seed", "7")), Double.parseDouble(opt.getOrDefault("errors", "0.3")));
            case "test" -> {
                String w = opt.getOrDefault("writer", "rules");
                if (w.startsWith("files:")) {
                    Path folder = Path.of(w.substring(6));
                    TestRunner.run(Path.of(args.get(0)), id -> new FileWriter(folder.resolve(id + ".json")), "AI recipes from " + folder.getFileName());
                } else if (w.equals("llm")) {
                    LlmWriter lw = new LlmWriter();
                    TestRunner.run(Path.of(args.get(0)), id -> lw, lw.name());
                } else TestRunner.run(Path.of(args.get(0)), id -> new RuleWriter(), "rules (no AI)");
            }
            case "packs" -> packs(Path.of(args.get(0)), Path.of(args.get(1)));
            case "verify" -> verify(Path.of(args.get(0)), opt.get("key"));
            case "selftest" -> { if (com.tallyproof.testkit.SelfTest.run() > 0) System.exit(1); }
            default -> System.out.print(HELP);
        }
    }

    static SheetStore load(List<String> sheets) throws Exception {
        SheetStore s = new SheetStore();
        for (String p : sheets) s.load(Path.of(p));
        return s;
    }

    static RecipeWriter writer(String spec) {
        if (spec.startsWith("file:")) return new FileWriter(Path.of(spec.substring(5)));
        if (spec.equals("llm")) return new LlmWriter();
        return new RuleWriter();
    }

    static void check(List<String> args, Map<String, String> opt) throws Exception {
        Path rp = Path.of(args.get(0));
        try (SheetStore s = load(args.subList(1, args.size()))) {
            Report r = new Report(rp.getFileName().toString(), ReportReader.read(rp));
            RecipeWriter w = writer(opt.getOrDefault("writer", "rules"));
            List<Result> res = new Checker(s).check(r, w.write(r, s));
            int m = 0, wr = 0, nc = 0;
            System.out.println("Report: " + rp.getFileName() + "   recipes by: " + w.name() + "\n");
            for (Result x : res) {
                String mark = switch (x.verdict) { case MATCHED -> "MATCHED "; case WRONG -> "WRONG   "; default -> "NOT CHECKED"; };
                switch (x.verdict) { case MATCHED -> m++; case WRONG -> wr++; default -> nc++; }
                System.out.println(mark + "  " + x.figure.text + "   (sentence " + (x.figure.sentence + 1) + ")");
                if (x.computed != null && x.verdict == Result.Verdict.WRONG) System.out.println("          source gives " + x.computed.round(new java.math.MathContext(8)).stripTrailingZeros().toPlainString());
                if (x.note != null) System.out.println("          " + x.note);
            }
            System.out.printf("%nMatched %d, wrong %d, couldn't check %d%n", m, wr, nc);
            if (opt.containsKey("json")) {
                ArrayNode arr = RecipeRunner.JSON.createArrayNode();
                for (Result x : res) {
                    ObjectNode o = arr.addObject();
                    o.put("sentence", x.figure.sentence).put("text", x.figure.text).put("verdict", x.verdict.name());
                    if (x.computed != null) o.put("source_value", x.computed.toPlainString());
                    if (x.note != null) o.put("note", x.note);
                    if (x.recipe != null) o.set("recipe", x.recipe);
                    ArrayNode cells = o.putArray("cells"); x.cells.forEach(cells::add);
                }
                RecipeRunner.JSON.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValue(Path.of(opt.get("json")).toFile(), arr);
            }
        }
    }

    static void verify(Path f, String key) throws Exception {
        var n = RecipeRunner.JSON.readTree(Files.readString(f));
        String record = n.path("record").asText(), sig = n.path("signature").asText();
        String pk = key != null ? key : n.path("publicKey").asText();
        var pub = java.security.KeyFactory.getInstance("Ed25519").generatePublic(new java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(pk)));
        var s = java.security.Signature.getInstance("Ed25519");
        s.initVerify(pub);
        s.update(record.getBytes(StandardCharsets.UTF_8));
        boolean ok = s.verify(java.util.Base64.getDecoder().decode(sig));
        var r = RecipeRunner.JSON.readTree(record);
        System.out.println(ok ? "SIGNATURE VALID: this record was signed by the key and has not been changed." : "SIGNATURE NOT VALID: the record was changed or signed by another key.");
        System.out.println("Report " + r.path("report").asText() + ", fingerprint " + r.path("reportSha256").asText());
        System.out.println("Figures: " + r.path("counts").path("matched").asInt() + " match, " + r.path("counts").path("wrong").asInt() + " wrong, " + r.path("counts").path("notChecked").asInt() + " not checked");
        if (key == null) System.out.println("Note: this used the key inside the file. To be sure it came from the real server, compare it with the key the server shows at /api/proof-key, or pass it with --key.");
        if (!ok) System.exit(1);
    }

    static void packs(Path dir, Path out) throws Exception {
        Files.createDirectories(out);
        Files.writeString(out.resolve("INSTRUCTIONS.txt"), Prompt.RULES, StandardCharsets.UTF_8);
        try (var st = Files.list(dir.resolve("cases"))) {
            for (Path cd : st.filter(Files::isDirectory).sorted().toList()) {
                List<Path> sheets = new ArrayList<>();
                Path rp = TestRunner.caseSheetsAndReport(cd, sheets);
                try (SheetStore s = new SheetStore()) {
                    for (Path p : sheets) s.load(p);
                    Report r = new Report(cd.getFileName().toString(), ReportReader.read(rp));
                    Files.writeString(out.resolve(cd.getFileName() + ".txt"), Prompt.inputs(r, s), StandardCharsets.UTF_8);
                }
            }
        }
        System.out.println("Wrote prompt files to " + out.toAbsolutePath());
    }
}
