package com.tallyproof.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeRunner;
import com.tallyproof.writer.LlmWriter;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;

/**
 * Small checks, one or more for each bug found in the end-to-end review (31 Dec 2026), so none comes back.
 * Run: java -jar tallyproof-engine-cli.jar selftest   (exits with 1 if any check fails)
 */
public class SelfTest {
    private static int pass, fail;

    private static void ok(boolean cond, String what) {
        if (cond) pass++; else { fail++; System.out.println("FAIL " + what); }
    }

    private static List<String> figs(String s) {
        List<String> out = new ArrayList<>();
        for (Figure f : new FigureFinder().find(0, s)) out.add(f.text);
        return out;
    }

    private static Figure one(String s, String text) { return new FigureFinder().parseText(0, s, text); }

    public static int run() throws Exception {
        // ---- reading numbers as written
        ok(figs("Total revenue was ₹42,63,139.").equals(List.of("₹42,63,139")), "Indian grouping 42,63,139 is one number");
        ok(one("Total revenue was ₹42,63,139.", "₹42,63,139").value.compareTo(new BigDecimal("4263139")) == 0, "Indian grouping value");
        ok(figs("More than ₹17,00,000 came in.").equals(List.of("₹17,00,000")), "17,00,000 is one number");
        ok(figs("Revenue was $4,830,000.").equals(List.of("$4,830,000")), "western grouping still works");
        ok(figs("Sales review for FY 2025-26, prepared on 15 May 2026.").isEmpty(), "a year range and a date are not figures");
        ok(figs("The meeting is at 10:30 on 2026-06-12.").isEmpty(), "times and ISO dates are not figures");
        ok(figs("Invoices dated 12/06/2026 were paid.").isEmpty(), "day/month/year dates are not figures");
        ok(figs("Margins held between 10-12% this year.").equals(List.of("10", "12%")), "a range is not a minus number");
        ok(one("The account fell to -5% overall.", "-5%").value.signum() < 0, "a real minus sign still counts");
        ok(one("Net result was −$1,200 for the year.", "−$1,200").value.compareTo(new BigDecimal("-1200")) == 0, "unicode minus before a currency sign");
        ok(one("Profit was $1.2 mn last year.", "$1.2 mn").value.compareTo(new BigDecimal("1200000")) == 0, "mn means million");
        ok(one("Sales hit ₹3.5 cr in May.", "₹3.5 cr").value.compareTo(new BigDecimal("35000000")) == 0, "cr means crore");
        ok(one("North revenue was more than ₹17,00,000.", "₹17,00,000").bound == Figure.Bound.AT_LEAST, "'more than' is a lower bound");
        ok(one("Returns stayed under 5% all year.", "5%").bound == Figure.Bound.AT_MOST, "'under' is an upper bound");
        ok(one("That is about ₹42.6 lakh.", "₹42.6 lakh").bound == Figure.Bound.ABOUT, "'about' allows a little room");
        ok(one("Revenue added up to €6.80M.", "€6.80M").bound == Figure.Bound.EXACT, "'added up to' is exact, not 'at most'");

        // ---- matching with bounds
        Figure more = one("North revenue was more than ₹17,00,000.", "₹17,00,000");
        JsonNode sum = RecipeRunner.JSON.readTree("{\"op\":\"sum\"}");
        ok(Checker.matches(more, new BigDecimal("1741002"), sum), "more than 17 lakh: 17.41 lakh agrees");
        ok(!Checker.matches(more, new BigDecimal("1600000"), sum), "more than 17 lakh: 16 lakh does not");
        Figure about = one("Costs rose by roughly 12% this year.", "12%");
        ok(Checker.matches(about, new BigDecimal("12.17"), RecipeRunner.JSON.readTree("{\"op\":\"pct_change\"}")), "roughly 12%: 12.17% agrees");

        // ---- sentences
        ok(Report.split("South missed its target by Rs. 67,138. Next steps follow.").size() == 2, "'Rs.' doesn't end a sentence");
        ok(Report.split("Spend was approx. 5% higher vs. Q1. Done.").size() == 2, "'approx.' and 'vs.' don't end a sentence");

        // ---- cells
        ok(SheetStore.toNumber("₹ 1,23,456").compareTo(new BigDecimal("123456")) == 0, "rupee sign with a space");
        ok(SheetStore.toNumber("Rs. 500").compareTo(new BigDecimal("500")) == 0, "Rs. before a number");
        ok(SheetStore.toNumber("1,200 USD").compareTo(new BigDecimal("1200")) == 0, "currency code after a number");
        ok(SheetStore.toNumber("(1,200)").compareTo(new BigDecimal("-1200")) == 0, "brackets mean minus");
        ok(SheetStore.toNumber("−3.5").compareTo(new BigDecimal("-3.5")) == 0, "unicode minus in a cell");
        ok(SheetStore.toNumber("12.5%").compareTo(new BigDecimal("12.5")) == 0, "percent text keeps the shown number");
        ok(SheetStore.isPlaceholder("-") && SheetStore.isPlaceholder("n/a") && !SheetStore.isPlaceholder("0"), "dashes and n/a are empty cells");
        ok(SheetStore.date("Jun-25", true).toString().equals("2025-06-01"), "Jun-25 is June 2025");
        ok(SheetStore.date("15/04/2025", true).toString().equals("2025-04-15"), "day-first dates");
        List<List<String>> rows = List.of(List.of("Sharma Traders - Sales", "", ""), List.of("Region", "Units", "Revenue"),
                List.of("North", "10", "100"), List.of("South", "12", "140"));
        ok(SheetStore.fromHeader(new ArrayList<>(rows)).get(0).get(0).equals("Region"), "a title row above the header is skipped");

        // a CSV with a quoted line break, a byte-order mark and a total row
        Path dir = Files.createTempDirectory("tp-selftest");
        Path csv = dir.resolve("q.csv");
        Files.write(csv, ("\uFEFFRegion,Notes,Sales\r\nNorth,\"two\nlines\",100\r\nSouth,ok,50\r\nTotal,,150\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Path semi = dir.resolve("w.csv");
        Files.write(semi, "Item;Cost\r\nPaper;€12\r\nInk;€30\r\n".getBytes(java.nio.charset.Charset.forName("windows-1252")));
        try (SheetStore st = new SheetStore()) {
            st.load(csv); st.load(semi);
            SheetStore.Table q = st.tables.get("q");
            ok(q != null && q.rows == 3 && q.column("region") != null, "a quoted line break doesn't split a row; the byte-order mark is gone");
            ok(q != null && q.totalRows == 1, "a Total row is noticed");
            BigDecimal s = new RecipeRunner(st).run(RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"q\",\"column\":\"sales\"}"));
            ok(s.compareTo(new BigDecimal("150")) == 0, "sums leave the Total row out");
            BigDecimal t = new RecipeRunner(st).run(RecipeRunner.JSON.readTree("{\"op\":\"value\",\"table\":\"q\",\"column\":\"sales\",\"where\":{\"region\":\"Total\"}}"));
            ok(t.compareTo(new BigDecimal("150")) == 0, "the Total row can still be read by name");
            BigDecimal w = new RecipeRunner(st).run(RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"w\",\"column\":\"cost\"}"));
            ok(w.compareTo(new BigDecimal("42")) == 0, "a Windows CSV with semicolons and euro signs is read");

            // ---- rows used behind a figure (batch 1)
            var parts = new RecipeRunner(st).rowsUsed(RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"q\",\"column\":\"sales\"}"), 50);
            ok(parts.size() == 1 && parts.get(0).total == 2 && parts.get(0).rows.size() == 2, "rows used: a sum lists its 2 rows, not the Total row");
            ok(parts.size() == 1 && parts.get(0).leftOutTotals == 1, "rows used: says 1 Total row was left out");
            ok(parts.size() == 1 && parts.get(0).headers.contains("Sales") && "sales".equals(parts.get(0).column), "rows used: shows the file's own column names and the column used");
            var two = new RecipeRunner(st).rowsUsed(RecipeRunner.JSON.readTree(
                    "{\"op\":\"share\",\"part\":{\"op\":\"value\",\"table\":\"q\",\"column\":\"sales\",\"where\":{\"region\":\"North\"}},\"whole\":{\"op\":\"sum\",\"table\":\"q\",\"column\":\"sales\"}}"), 50);
            ok(two.size() == 2 && two.get(0).role.equals("The part") && two.get(0).total == 1 && two.get(1).role.equals("The whole"), "rows used: a share shows its part and its whole");
            var lim = new RecipeRunner(st).rowsUsed(RecipeRunner.JSON.readTree("{\"op\":\"count\",\"table\":\"q\"}"), 1);
            ok(lim.get(0).rows.size() == 1 && lim.get(0).total == 2, "rows used: the list is cut at the limit but the count stays true");
            Path wide = dir.resolve("wide.csv");
            StringBuilder wb = new StringBuilder();
            for (int i = 0; i < 60; i++) wb.append(i == 0 ? "" : ",").append("c").append(i);
            wb.append("\n");
            for (int r = 0; r < 200; r++) { for (int i = 0; i < 60; i++) wb.append(i == 0 ? "" : ",").append(r + i); wb.append("\n"); }
            Files.writeString(wide, wb.toString());
            st.load(wide);
            var wp = new RecipeRunner(st).rowsUsed(RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"wide\",\"column\":\"c59\"}"), 100);
            ok(wp.get(0).headers.size() == RecipeRunner.MAX_SHOWN_COLUMNS && wp.get(0).headers.contains("c59") && wp.get(0).hiddenColumns == 20, "rows used: a wide sheet shows 40 columns, always with the one used");
            ok(wp.get(0).rows.size() * wp.get(0).headers.size() <= RecipeRunner.MAX_CELLS_PER_PART && wp.get(0).total == 200, "rows used: a big sheet is cut to a safe size, but the count stays true");
            boolean refused = false;
            try { new RecipeRunner(st).rowsUsed(RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"q\",\"column\":\"sales\\\" ; DROP TABLE q; --\"}"), 5); }
            catch (com.tallyproof.recipe.RecipeError e) { refused = true; }
            ok(refused, "rows used: a made-up column name is refused, never run");
        }
        CheckServiceLikeCleanup.delete(dir);

        // ---- money kept as minus numbers
        try (SheetStore st = new SheetStore()) {
            Path c = dir.resolve("c.csv"); Files.createDirectories(dir);
            Files.writeString(c, "Line,Y1,Y2\nCosts,-100,-112\n");
            st.load(c);
            BigDecimal g = new RecipeRunner(st).run(RecipeRunner.JSON.readTree(
                    "{\"op\":\"pct_change\",\"from\":{\"op\":\"value\",\"table\":\"c\",\"column\":\"y1\",\"where\":{\"line\":\"Costs\"}},\"to\":{\"op\":\"value\",\"table\":\"c\",\"column\":\"y2\",\"where\":{\"line\":\"Costs\"}}}"));
            ok(g.compareTo(new BigDecimal("12")) == 0, "costs from -100 to -112 rose 12%");
        }
        CheckServiceLikeCleanup.delete(dir);

        // ---- an AI answer that was cut off part-way keeps the figures that arrived whole
        String cut = "```json\n[{\"sentence\":1,\"text\":\"5%\",\"recipe\":null},{\"sentence\":2,\"text\":\"$4";
        ok(RecipeRunner.JSON.readTree(LlmWriter.extractJson(cut)).size() == 1, "a cut-off AI answer is salvaged");

        // ---- batch 2: the corrected number, written like the figure it replaces
        ok("₹52,138".equals(Corrector.suggest(one("South missed by ₹67,138.", "₹67,138"), new BigDecimal("52138"), null)), "fix keeps the rupee sign and commas");
        ok("₹41.8 lakh".equals(Corrector.suggest(one("That is about ₹42.6 lakh.", "₹42.6 lakh"), new BigDecimal("4180000"), null)), "fix stays in lakh with one decimal");
        ok("₹17,41,002".equals(Corrector.suggest(one("North made ₹17,00,000.", "₹17,00,000"), new BigDecimal("1741002"), null)), "fix keeps Indian grouping");
        ok("$4,912,300".equals(Corrector.suggest(one("Revenue was $4,830,000.", "$4,830,000"), new BigDecimal("4912300"), null)), "fix keeps western grouping");
        ok("14.3%".equals(Corrector.suggest(one("Costs rose 12.0% this year.", "12.0%"), new BigDecimal("14.29"), RecipeRunner.JSON.readTree("{\"op\":\"pct_change\"}"))), "fix keeps a percent and its decimals");
        ok("9%".equals(Corrector.suggest(one("Sales fell 7% in May.", "7%"), new BigDecimal("-9.2"), RecipeRunner.JSON.readTree("{\"op\":\"pct_change\"}"))), "a fall keeps its direction word, so no minus is added");
        ok("€6.81M".equals(Corrector.suggest(one("Revenue was €6.80M.", "€6.80M"), new BigDecimal("6812000"), null)), "fix stays in millions");
        Figure fx = one("South missed its target by Rs. 67,138.", "Rs. 67,138");
        ok("South missed its target by Rs. 52,138.".equals(Corrector.inSentence("South missed its target by Rs. 67,138.", fx, Corrector.suggest(fx, new BigDecimal("52138"), null))), "the corrected sentence reads right");
        Report rb = new Report("r", "First line here. Second one.\n\nNew paragraph.");
        ok(rb.rebuild(Map.of(1, "Second fixed.")).equals("First line here. Second fixed.\n\nNew paragraph.\n"), "a corrected report keeps its paragraphs");

        // ---- batch 2: likely causes in plain words
        ok(String.valueOf(Causes.arithmetic(one("Units were 4,358.", "4,358"), new BigDecimal("4538"), null)).startsWith("two digits look swapped"), "cause: swapped digits");
        ok(String.valueOf(Causes.arithmetic(one("Units were 4,338.", "4,338"), new BigDecimal("4538"), null)).startsWith("one digit is different"), "cause: one digit");
        ok(String.valueOf(Causes.arithmetic(one("East was 61% of sales.", "61%"), new BigDecimal("16.1471"), null)).startsWith("two digits look swapped"), "cause: swapped digits in a 2-digit share");
        ok(!String.valueOf(Causes.arithmetic(one("There were 22 orders.", "22"), new BigDecimal("28"), null)).contains("digit"), "cause: no digit slip claimed for 22 against 28");
        ok(String.valueOf(Causes.arithmetic(one("Revenue was $4,830.", "$4,830"), new BigDecimal("4830000"), null)).contains("1,000 times smaller"), "cause: thousands and units mixed up");
        ok(String.valueOf(Causes.arithmetic(one("Margin was 41.8%.", "41.8%"), new BigDecimal("0.418"), null)).contains("100 times"), "cause: share written as a percent");
        ok(String.valueOf(Causes.arithmetic(one("Revenue was $1,240.", "$1,240"), new BigDecimal("-1240"), null)).contains("fall"), "cause: the sign is the other way");
        ok(String.valueOf(Causes.arithmetic(one("Average was 12.4.", "12.4"), new BigDecimal("12.46"), null)).contains("rounded"), "cause: rounded the wrong way");
        ok(String.valueOf(Causes.arithmetic(one("Revenue was $5,000.", "$5,000"), new BigDecimal("4000"), null)).contains("25.0% higher"), "cause: otherwise says how far off it is");

        // ---- batch 2: strictness
        Figure st = one("Revenue was $4,830,000.", "$4,830,000");
        ok(!Checker.matches(st, new BigDecimal("4845000"), sum, Checker.slackFor("exact")), "strict: 0.3% off is wrong");
        ok(Checker.matches(st, new BigDecimal("4845000"), sum, Checker.slackFor("half")), "within 0.5%: 0.3% off agrees");
        ok(!Checker.matches(st, new BigDecimal("4900000"), sum, Checker.slackFor("half")) && Checker.matches(st, new BigDecimal("4900000"), sum, Checker.slackFor("two")), "within 2%: 1.4% off agrees, but not within 0.5%");

        // ---- batch 2: a Total row counted twice is named as the cause
        Path tdir = Files.createTempDirectory("tp-selftest2");
        try (SheetStore st2 = new SheetStore()) {
            Path tc = tdir.resolve("t.csv");
            Files.writeString(tc, "Region,Sales\nNorth,100\nSouth,50\nTotal,150\n");
            st2.load(tc);
            Report rr = new Report("r", "Sales were 300 in all.");
            List<Result> rs = new Checker(st2).check(rr, List.of(new Planned(0, "300", "x", RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"t\",\"column\":\"sales\"}"), null)));
            Result r0 = rs.stream().filter(x -> "300".equals(x.figure.text)).findFirst().orElseThrow();
            ok(r0.verdict == Result.Verdict.WRONG && String.valueOf(r0.cause).contains("Total"), "cause: a Total row added in is named");
            ok("150".equals(r0.suggestion), "and the fix gives the sheets' number");
        }
        CheckServiceLikeCleanup.delete(tdir);

        // ---- the closer-match rule: a filter the report didn't mean (found on a live check: Search spend read as Q2 only)
        {
            Path wd = Files.createTempDirectory("tp-wider");
            com.tallyproof.io.SheetStore sw = new com.tallyproof.io.SheetStore();
            Path wc = wd.resolve("campaigns.csv");
            Files.writeString(wc, "Channel,Quarter,Spend\nSearch,Q1,12439.5\nSearch,Q2,13980.5\nEmail,Q1,4100\nEmail,Q2,5000\n");
            sw.load(wc);
            Report wr = new Report("r", "Search spend was $26.5k.");
            List<Result> ws = new Checker(sw).check(wr, List.of(new Planned(0, "$26.5k", "x",
                    RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"campaigns\",\"column\":\"spend\",\"where\":{\"channel\":\"Search\",\"quarter\":\"Q2\"}}"), null)));
            Result w0 = ws.stream().filter(x -> "$26.5k".equals(x.figure.text)).findFirst().orElseThrow();
            ok(w0.verdict == Result.Verdict.WRONG, "closer match: still wrong (26,420 is not 26.5k)");
            ok(w0.wider != null && w0.wider.compareTo(new BigDecimal("26420")) == 0 && !w0.widerRecipe.path("where").has("quarter"), "closer match: the wider reading without the quarter filter is found");
            ok(String.valueOf(w0.cause).contains("every Quarter, not only Quarter Q2") && "$26.4k".equals(w0.suggestion), "closer match: the cause names the filter and the fix uses the wider number (" + w0.cause + " / " + w0.suggestion + ")");
            Report far = new Report("r", "Search spend was $40k.");
            Result f0 = new Checker(sw).check(far, List.of(new Planned(0, "$40k", "x",
                    RecipeRunner.JSON.readTree("{\"op\":\"sum\",\"table\":\"campaigns\",\"column\":\"spend\",\"where\":{\"channel\":\"Search\",\"quarter\":\"Q2\"}}"), null)))
                    .stream().filter(x -> "$40k".equals(x.figure.text)).findFirst().orElseThrow();
            ok(f0.wider == null, "closer match: not offered when the wider number isn't close either");
            CheckServiceLikeCleanup.delete(wd);
        }

        // ---- Markdown reports read as people read them (found checking a .md report on the live site)
        {
            String plain = com.tallyproof.io.Markdown.toPlain("# Q2 review\n\n- Search spend was **$26.5k**.\n- Net result was $10,520.\n\n| Channel | Spend |\n|---|---|\n| Search | $26.4k |\n");
            Report mr = new Report("m.md", plain);
            ok(mr.sentences.contains("Search spend was $26.5k.") && mr.sentences.contains("Net result was $10,520."), "Markdown list items lose their - and ** and stand alone");
            ok(mr.sentences.contains("Channel: Search; Spend: $26.4k"), "a Markdown table row reads as one line that names its columns");
            ok(mr.sentences.stream().noneMatch(x -> x.contains("|") || x.contains("---")), "no table pipes or rules are left");
        }

        System.out.println("self-test: " + pass + " passed, " + fail + " failed");
        return fail;
    }

    /** small helper so this file doesn't depend on the web module */
    static class CheckServiceLikeCleanup {
        static void delete(Path p) {
            try (var st = Files.walk(p)) { st.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete()); } catch (Exception ignored) { }
        }
    }
}
