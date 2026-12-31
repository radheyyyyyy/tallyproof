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

    public Checker(SheetStore store) { this.store = store; }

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
        if (matches(r.figure, r.computed, r.recipe)) {
            r.verdict = Result.Verdict.MATCHED;
            return;
        }
        r.verdict = Result.Verdict.WRONG;
        String near = nearby(r.figure, r.recipe);
        r.note = near == null ? null : "the written number matches if " + near;
    }

    static boolean isChange(JsonNode recipe) {
        String op = recipe.path("op").asText();
        return op.equals("pct_change") || op.equals("pp_change") || op.equals("cagr") || op.equals("diff");
    }

    public static boolean matches(Figure f, BigDecimal computed, JsonNode recipe) {
        BigDecimal stated = f.value;
        BigDecimal got = computed;
        if (isChange(recipe) && f.signHint == 0) { stated = stated.abs(); got = got.abs(); }
        BigDecimal tol = f.halfStep.add(got.abs().multiply(TINY)).add(TINY);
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

    private String nearby(Figure f, JsonNode recipe) {
        List<Variant> vs = new ArrayList<>();
        variants(recipe, recipe, vs);
        for (int i = 0; i < vs.size() && i < 300; i++) {
            Variant v = vs.get(i);
            try {
                BigDecimal x = new RecipeRunner(store).run(v.recipe);
                if (matches(f, x, v.recipe)) return v.what;
            } catch (RecipeError ignored) { }
        }
        return null;
    }

    private record Variant(JsonNode recipe, String what) { }

    private void variants(JsonNode root, JsonNode node, List<Variant> out) {
        if (!node.isObject()) return;
        String op = node.path("op").asText();
        if (RecipeRunner.LEAF.contains(op)) {
            for (String other : List.of("sum", "avg", "median", "max", "min")) {
                if (other.equals(op) || op.equals("count") || op.equals("count_distinct")) continue;
                out.add(new Variant(replace(root, node, ((ObjectNode) node.deepCopy()).put("op", other)), op + " is replaced by " + other));
            }
            JsonNode w = node.get("where");
            SheetStore.Table t = store.tables.get(node.path("table").asText().toLowerCase(Locale.ROOT));
            if (w != null && w.isObject() && t != null) {
                for (Iterator<String> it = w.fieldNames(); it.hasNext(); ) {
                    String key = it.next();
                    SheetStore.Column c = t.column(key);
                    if (c == null || c.numeric || !w.get(key).isTextual() || c.sampleValues.size() > 15) continue;
                    for (String val : c.sampleValues) {
                        if (val.equalsIgnoreCase(w.get(key).asText())) continue;
                        ObjectNode copy = node.deepCopy();
                        ((ObjectNode) copy.get("where")).put(key, val);
                        out.add(new Variant(replace(root, node, copy), key + " " + w.get(key).asText() + " is replaced by " + val));
                    }
                    ObjectNode drop = node.deepCopy();
                    ((ObjectNode) drop.get("where")).remove(key);
                    out.add(new Variant(replace(root, node, drop), "the filter on " + key + " is dropped"));
                }
            }
            return;
        }
        if (op.equals("pct_change") || op.equals("pp_change")) {
            String other = op.equals("pct_change") ? "pp_change" : "pct_change";
            out.add(new Variant(replace(root, node, ((ObjectNode) node.deepCopy()).put("op", other)),
                    op.equals("pct_change") ? "it is read as a change in percentage points" : "it is read as a percent change"));
        }
        if (op.equals("ratio")) {
            ObjectNode c = node.deepCopy();
            c.put("percent", !node.path("percent").asBoolean(false));
            out.add(new Variant(replace(root, node, c), "it is read with or without the times-100"));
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
