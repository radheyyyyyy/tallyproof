package com.tallyproof.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeError;
import com.tallyproof.recipe.RecipeRunner;

import java.math.BigDecimal;
import java.util.*;

/**
 * Steps 5 to 7: run each recipe in code, compare with the report allowing for the rounding
 * the writer used, try nearby recipes when it does not match, and give the verdict.
 */
public class Checker {
    private final SheetStore store;
    private final FigureFinder finder = new FigureFinder();
    private static final BigDecimal TINY = new BigDecimal("0.000000001");
    private static final BigDecimal ABOUT_SHARE = new BigDecimal("0.05");

    /** how close a number must be: 0 = exact to the last digit written; 0.005 = within 0.5%; 0.02 = within 2% */
    private final BigDecimal slack;

    public Checker(SheetStore store) { this(store, BigDecimal.ZERO); }
    public Checker(SheetStore store, BigDecimal slack) { this.store = store; this.slack = slack == null ? BigDecimal.ZERO : slack; }

    /** the strictness levels people can pick, by name */
    public static BigDecimal slackFor(String level) {
        return switch (level == null ? "" : level) { case "half" -> new BigDecimal("0.005"); case "two" -> new BigDecimal("0.02"); default -> BigDecimal.ZERO; };
    }

    public List<Result> check(Report report, List<Planned> plans) {
        List<Result> out = new ArrayList<>();
        Set<String> covered = new HashSet<>();
        for (Planned p : plans) {
            Result r = new Result();
            r.label = p.label;
            r.recipe = p.recipe;
            if (p.sentence < 0 || p.sentence >= report.sentences.size()) {
                r.verdict = Result.Verdict.NOT_CHECKED; r.note = "sentence number out of range"; r.sentenceText = "";
                Figure f = new Figure(); f.text = p.text; f.sentence = p.sentence; r.figure = f;
                out.add(r); continue;
            }
            String s = report.sentences.get(p.sentence);
            r.sentenceText = s;
            Figure f = p.text == null ? null : finder.parseText(p.sentence, s, p.text);
            if (f == null) {
                f = new Figure(); f.text = p.text; f.sentence = p.sentence;
                r.figure = f; r.verdict = Result.Verdict.NOT_CHECKED; r.note = "could not read the number as written";
                out.add(r); continue;
            }
            r.figure = f;
            covered.add(p.sentence + "|" + f.start);
            judge(r);
            out.add(r);
        }
        // every number in the report shows up, even if the writer skipped it
        for (int i = 0; i < report.sentences.size(); i++) {
            for (Figure f : finder.find(i, report.sentences.get(i))) {
                if (covered.contains(i + "|" + f.start)) continue;
                Result r = new Result();
                r.figure = f; r.sentenceText = report.sentences.get(i);
                r.verdict = Result.Verdict.NOT_CHECKED; r.note = "the AI didn't say which cells this number comes from";
                out.add(r);
            }
        }
        out.sort(Comparator.comparingInt((Result x) -> x.figure.sentence).thenComparingInt(x -> x.figure.start));
        return out;
    }

    private void judge(Result r) {
        if (r.recipe == null || r.recipe.isNull()) {
            r.verdict = Result.Verdict.NOT_CHECKED;
            r.note = "no cells in the spreadsheets were found for this figure";
            return;
        }
        RecipeRunner run = new RecipeRunner(store);
        try {
            r.computed = run.run(r.recipe);
            r.cells.addAll(run.trail);
        } catch (RecipeError e) {
            r.verdict = Result.Verdict.NOT_CHECKED;
            r.note = e.getMessage();
            return;
        }
        if (matches(r.figure, r.computed, r.recipe, slack)) {
            r.verdict = Result.Verdict.MATCHED;
            return;
        }
        r.verdict = Result.Verdict.WRONG;
        Variant near = nearby(r.figure, r.recipe);
        r.note = near == null ? null : "the written number matches if " + near.what();
        r.cause = near != null ? near.why() : Causes.arithmetic(r.figure, r.computed, r.recipe);
        r.suggestion = Corrector.suggest(r.figure, r.computed, r.recipe);
        if (near == null) wider(r);
    }

    /**
     * The closer-match rule. When the AI adds a filter the report didn't mean ("Search spend", read as Search in Q2 only),
     * the sheets' number is far from the figure and the fix would be wrong too. If dropping one filter lands within 3% of
     * the figure, and at least four times closer than before, that wider reading is the likely meaning: the cause says so,
     * and the fix uses the wider number. The verdict stays wrong, because even then the figure doesn't agree.
     */
    private void wider(Result r) {
        BigDecimal stated = r.figure.value.abs();
        if (stated.signum() == 0 || r.computed == null) return;
        BigDecimal gapNow = r.computed.abs().subtract(stated).abs().divide(stated, java.math.MathContext.DECIMAL64);
        List<Variant> vs = new ArrayList<>();
        variants(r.recipe, r.recipe, vs);
        Variant best = null; BigDecimal bestX = null, bestGap = null;
        for (Variant v : vs) {
            if (!v.what().startsWith("the filter on ")) continue;
            try {
                BigDecimal x = new RecipeRunner(store).run(v.recipe());
                BigDecimal gap = x.abs().subtract(stated).abs().divide(stated, java.math.MathContext.DECIMAL64);
                if (gap.compareTo(WIDER_CLOSE) <= 0 && gap.multiply(BigDecimal.valueOf(4)).compareTo(gapNow) < 0 && (bestGap == null || gap.compareTo(bestGap) < 0)) {
                    best = v; bestX = x; bestGap = gap;
                }
            } catch (RecipeError ignored) { }
        }
        if (best == null) return;
        r.wider = bestX; r.widerRecipe = best.recipe();
        String[] d = dropInfo.get(best.recipe());
        String fix = Corrector.suggest(r.figure, bestX, best.recipe());
        r.cause = (d == null ? "the figure seems to cover more rows than the working-out uses"
                             : "the figure seems to be for every " + d[0] + ", not only " + d[0] + " " + d[1])
                + ". Counted that way the sheets give " + fix + ", so it is still a little off";
        r.suggestion = Corrector.suggest(r.figure, bestX, best.recipe());
    }

    private static final BigDecimal WIDER_CLOSE = new BigDecimal("0.03");
    /** for a variant made by dropping a filter: the column's name and the value that was filtered on */
    private final Map<JsonNode, String[]> dropInfo = new IdentityHashMap<>();

    public static boolean isChange(JsonNode recipe) {
        String op = recipe.path("op").asText();
        return op.equals("pct_change") || op.equals("pp_change") || op.equals("cagr") || op.equals("diff");
    }

    public static boolean matches(Figure f, BigDecimal computed, JsonNode recipe) { return matches(f, computed, recipe, BigDecimal.ZERO); }

    public static boolean matches(Figure f, BigDecimal computed, JsonNode recipe, BigDecimal slack) {
        BigDecimal stated = f.value;
        BigDecimal got = computed;
        if (isChange(recipe) && f.signHint == 0) { stated = stated.abs(); got = got.abs(); }
        BigDecimal tol = f.halfStep.add(got.abs().multiply(TINY)).add(TINY);
        if (slack != null && slack.signum() > 0) tol = tol.max(stated.abs().multiply(slack));
        BigDecimal gap = got.subtract(stated);           // positive when the sheet gives more
        return switch (f.bound == null ? Figure.Bound.EXACT : f.bound) {
            case AT_LEAST -> gap.compareTo(tol.negate()) >= 0;   // "more than 300": 318 agrees
            case AT_MOST -> gap.compareTo(tol) <= 0;             // "under 5%": 4.2% agrees
            // "about 40": within the rounding written, or within 5% of the figure, whichever is wider
            case ABOUT -> gap.abs().compareTo(tol.max(stated.abs().multiply(ABOUT_SHARE))) <= 0;
            default -> gap.abs().compareTo(tol) <= 0;
        };
    }

    // ---- nearby search: change one thing in the recipe and see if the written number appears ----

    private Variant nearby(Figure f, JsonNode recipe) {
        List<Variant> vs = new ArrayList<>();
        variants(recipe, recipe, vs);
        for (int i = 0; i < vs.size() && i < 300; i++) {
            Variant v = vs.get(i);
            try {
                RecipeRunner rr = new RecipeRunner(store);
                rr.keepTotals = v.keepTotals();
                BigDecimal x = rr.run(v.recipe);
                if (matches(f, x, v.recipe, slack)) return v;
            } catch (RecipeError ignored) { }
        }
        return null;
    }

    /** a recipe with one thing changed: what changed (for the hint) and why it may have happened (plain words) */
    private record Variant(JsonNode recipe, String what, String why, boolean keepTotals) {
        Variant(JsonNode recipe, String what, String why) { this(recipe, what, why, false); }
    }

    private static final Map<String, String> OP_WORDS = Map.of("sum", "the total", "avg", "the average", "median", "the middle value",
            "max", "the largest value", "min", "the smallest value", "value", "the single value");

    private String header(SheetStore.Table t, String col) { SheetStore.Column c = t == null ? null : t.column(col); return c == null ? col : c.header; }

    private void variants(JsonNode root, JsonNode node, List<Variant> out) {
        if (!node.isObject()) return;
        String op = node.path("op").asText();
        if (RecipeRunner.LEAF.contains(op)) {
            for (String other : List.of("sum", "avg", "median", "max", "min")) {
                if (other.equals(op) || op.equals("count") || op.equals("count_distinct")) continue;
                out.add(new Variant(replace(root, node, ((ObjectNode) node.deepCopy()).put("op", other)), op + " is replaced by " + other,
                        "the report seems to give " + OP_WORDS.getOrDefault(other, other) + " where " + OP_WORDS.getOrDefault(op, op) + " was meant"));
            }
            JsonNode w = node.get("where");
            SheetStore.Table t = store.tables.get(node.path("table").asText().toLowerCase(Locale.ROOT));
            if (t != null && t.totalRows > 0 && !op.equals("value") && !op.equals("count"))
                out.add(new Variant(root, "the rows labelled Total are counted too",
                        "the rows labelled Total seem to be added in, so those amounts are counted twice", true));
            if (w != null && w.isObject() && t != null) {
                for (Iterator<String> it = w.fieldNames(); it.hasNext(); ) {
                    String key = it.next();
                    SheetStore.Column c = t.column(key);
                    if (c == null || c.numeric || !w.get(key).isTextual() || c.sampleValues.size() > 15) continue;
                    for (String val : c.sampleValues) {
                        if (val.equalsIgnoreCase(w.get(key).asText())) continue;
                        ObjectNode copy = node.deepCopy();
                        ((ObjectNode) copy.get("where")).put(key, val);
                        out.add(new Variant(replace(root, node, copy), key + " " + w.get(key).asText() + " is replaced by " + val,
                                "the number fits " + header(t, key) + " " + val + ", not " + w.get(key).asText() + ", so it was likely taken from the wrong row"));
                    }
                    ObjectNode drop = node.deepCopy();
                    ((ObjectNode) drop.get("where")).remove(key);
                    JsonNode dropped = replace(root, node, drop);
                    dropInfo.put(dropped, new String[]{header(t, key), w.get(key).asText()});
                    out.add(new Variant(dropped, "the filter on " + key + " is dropped",
                            "the number fits every row, not only " + header(t, key) + " " + w.get(key).asText() + ", so a filter was likely missed"));
                }
            }
            return;
        }
        if (op.equals("pct_change") || op.equals("pp_change")) {
            String other = op.equals("pct_change") ? "pp_change" : "pct_change";
            String what = op.equals("pct_change") ? "it is read as a change in percentage points" : "it is read as a percent change";
            out.add(new Variant(replace(root, node, ((ObjectNode) node.deepCopy()).put("op", other)), what,
                    op.equals("pct_change") ? "the report seems to give the change in percentage points, not the percent change"
                                            : "the report seems to give the percent change, not the change in percentage points"));
        }
        if (op.equals("ratio")) {
            ObjectNode c = node.deepCopy();
            c.put("percent", !node.path("percent").asBoolean(false));
            out.add(new Variant(replace(root, node, c), "it is read with or without the times-100",
                    "the number is off by a factor of 100, so a share may have been written as a percent or the other way round"));
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
            JsonNode child = it.next().getValue();
            if (child.isObject()) variants(root, child, out);
            else if (child.isArray()) for (JsonNode x : child) variants(root, x, out);
        }
    }

    /** copy of root where the (identity) node is swapped for replacement */
    private JsonNode replace(JsonNode root, JsonNode target, JsonNode replacement) {
        if (root == target) return replacement;
        if (root.isObject()) {
            ObjectNode copy = RecipeRunner.JSON.createObjectNode();
            for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                copy.set(e.getKey(), replace(e.getValue(), target, replacement));
            }
            return copy;
        }
        if (root.isArray()) {
            ArrayNode a = RecipeRunner.JSON.createArrayNode();
            for (JsonNode x : root) a.add(replace(x, target, replacement));
            return a;
        }
        return root;
    }
}
