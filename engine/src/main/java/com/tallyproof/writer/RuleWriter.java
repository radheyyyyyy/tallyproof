package com.tallyproof.writer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeRunner;

import java.util.*;
import java.util.regex.*;

/**
 * The no-AI fallback. Plain rules read each sentence: which column it talks about (by header words
 * and a small list of common business words), which filter values it names (Q3, North, March...),
 * and what kind of figure it is (total, average, median, share, change, margin...). It uses a few
 * built-in recipes for common figures like gross margin and conversion rate (the start of the
 * recipe library). It is weaker than an AI on unusual wording and is meant as a baseline.
 */
public class RuleWriter implements RecipeWriter {
    public String name() { return "rules (no AI)"; }

    private static final Map<String, List<String>> SYN = new LinkedHashMap<>();
    static {
        SYN.put("order_value", List.of("sales", "sold", "order value", "order", "orders"));
        SYN.put("revenue", List.of("revenue", "sales", "turnover", "brought in"));
        SYN.put("cogs", List.of("cost of goods", "cost of sales", "cogs"));
        SYN.put("opex", List.of("operating costs", "operating cost", "opex", "operating expenses"));
        SYN.put("spend", List.of("spend", "spent", "cost", "budget"));
        SYN.put("signups", List.of("sign-ups", "sign-up", "signups", "signup"));
        SYN.put("clicks", List.of("clicks", "click"));
        SYN.put("new_customers", List.of("new customers", "new customer"));
        SYN.put("customers", List.of("customers", "customer"));
        SYN.put("profit", List.of("profit"));
        SYN.put("discount", List.of("discounts", "discount"));
    }
    private static final List<String> PERIOD_COLS = List.of("quarter", "month", "year", "period", "week", "date");
    private static final List<String> MONTH_ORDER = List.of("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december");

    private final FigureFinder finder = new FigureFinder();
    private SheetStore store;

    record Mention(String table, String column, String value, int pos, boolean period) { }

    @Override
    public List<Planned> write(Report report, SheetStore sheets) {
        this.store = sheets;
        List<Planned> out = new ArrayList<>();
        for (int i = 0; i < report.sentences.size(); i++) {
            String s = report.sentences.get(i);
            sentence = s;
            List<Figure> figs = finder.find(i, s);
            if (figs.isEmpty()) continue;
            List<Mention> ms = mentions(s);
            mentionedTables = new HashSet<>();
            for (Mention m : ms) mentionedTables.add(m.table);
            for (Figure f : figs) {
                JsonNode r;
                String why = null;
                try { r = recipeFor(s, f, figs, ms); } catch (RuntimeException e) { r = null; why = e.getMessage(); }
                out.add(new Planned(i, f.text, null, r, r == null ? (why == null ? "rules could not work out a recipe" : why) : null));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ mentions

    private List<Mention> mentions(String s) {
        List<Mention> out = new ArrayList<>();
        String low = s.toLowerCase(Locale.ROOT);
        for (SheetStore.Table t : store.tables.values()) {
            for (SheetStore.Column c : t.columns) {
                boolean period = PERIOD_COLS.stream().anyMatch(p -> c.name.contains(p));
                if (!c.numeric && c.sampleValues.size() <= 40) {
                    for (String v : c.sampleValues) {
                        Matcher m = Pattern.compile("\\b" + Pattern.quote(v.toLowerCase(Locale.ROOT)) + "\\b").matcher(low);
                        while (m.find()) out.add(new Mention(t.name, c.name, v, m.start(), period));
                    }
                } else if (c.numeric && period) {
                    Matcher m = Pattern.compile("\\b(19|20)\\d\\d\\b").matcher(low);
                    while (m.find()) {
                        String y = m.group();
                        if (c.min != null && Double.parseDouble(y) >= c.min.doubleValue() && Double.parseDouble(y) <= c.max.doubleValue())
                            out.add(new Mention(t.name, c.name, y, m.start(), true));
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ measures

    record Measure(String table, String column, int score, int pos) { }

    private Set<String> mentionedTables = Set.of();

    private List<Measure> measures(String low) {
        List<Measure> out = new ArrayList<>();
        for (SheetStore.Table t : store.tables.values()) {
            for (SheetStore.Column c : t.columns) {
                if (!c.numeric || PERIOD_COLS.stream().anyMatch(p -> c.name.contains(p))) continue;
                List<String> words = new ArrayList<>(SYN.getOrDefault(c.name, List.of()));
                words.add(c.name.replace('_', ' '));
                words.add(c.header.toLowerCase(Locale.ROOT));
                int best = 0, pos = Integer.MAX_VALUE;
                for (String w : words) {
                    Matcher m = Pattern.compile("\\b" + Pattern.quote(w) + "\\b").matcher(low);
                    if (m.find()) { best = Math.max(best, w.length()); pos = Math.min(pos, m.start()); }
                }
                if (best > 0) out.add(new Measure(t.name, c.name, best, pos));
            }
        }
        // "new customers" beats "customers"
        out.removeIf(m -> m.column.equals("customers") && out.stream().anyMatch(o -> o.column.equals("new_customers")));
        out.sort(Comparator.comparingInt((Measure m) -> -m.score)
                .thenComparingInt(m -> mentionedTables.contains(m.table) ? 0 : 1).thenComparingInt(m -> m.pos));
        return out;
    }

    private String tableWith(String column) {
        for (String n : mentionedTables) if (store.tables.get(n).column(column) != null) return n;
        for (SheetStore.Table t : store.tables.values()) if (t.column(column) != null) return t.name;
        return null;
    }

    private String tableWith(String column, String prefer) {
        if (prefer != null && store.tables.get(prefer).column(column) != null) return prefer;
        return tableWith(column);
    }

    // ------------------------------------------------------------------ the recipe

    private JsonNode recipeFor(String s, Figure f, List<Figure> figs, List<Mention> ms) {
        String low = s.toLowerCase(Locale.ROOT);
        boolean change = f.signHint != 0 || f.unit == Figure.Unit.POINTS
                || (f.unit == Figure.Unit.PERCENT && Pattern.compile("\\b(growth|change|up|down|grew|rose|fell)\\b").matcher(window(low, f, 30).replace("made up", "")).find()
                    && !low.contains("of all") && !low.contains("share"));
        boolean compound = low.contains("compound") || low.contains("cagr") || low.contains("a year, compounded");
        boolean gap = f.unit != Figure.Unit.PERCENT && Pattern.compile("\\b(more than|higher than|less than|lower than|ahead of|behind)\\b|\\bmore on\\b").matcher(low).find();

        // what level is being talked about
        LevelSpec level = level(low, f);
        if (level == null) throw new RuntimeException("no column in the sheets fits this sentence");

        List<Mention> periods = ms.stream().filter(Mention::period).toList();
        List<Mention> segs = ms.stream().filter(m -> !m.period).toList();

        if (compound) {
            List<String> years = distinctValues(periods);
            if (years.size() < 2) throw new RuntimeException("needs two years");
            String y0 = years.get(0), y1 = years.get(years.size() - 1);
            ObjectNode r = obj("cagr");
            r.set("from", level.build(this, filtersFor(segs, List.of(pick(periods, y0)))));
            r.set("to", level.build(this, filtersFor(segs, List.of(pick(periods, y1)))));
            r.put("years", Double.parseDouble(y1) - Double.parseDouble(y0));
            return r;
        }
        if (change) {
            List<String> pv = orderedPeriods(periods);
            String from, to;
            if (pv.size() >= 2) { from = pv.get(0); to = pv.get(pv.size() - 1); }
            else if (pv.size() == 1) { to = pv.get(0); from = previous(periods, to); }
            else throw new RuntimeException("no periods named for the change");
            ObjectNode r = obj(f.unit == Figure.Unit.POINTS ? "pp_change" : "pct_change");
            r.set("from", level.build(this, filtersFor(segs, List.of(pick(periods, from)))));
            r.set("to", level.build(this, filtersFor(segs, List.of(pick(periods, to)))));
            return r;
        }
        if (gap && segs.size() >= 2) {
            List<String> sv = distinctValues(segs);
            ObjectNode r = obj("diff");
            Mention a = pick(segs, sv.get(0)), b = pick(segs, sv.get(1));
            r.set("a", level.build(this, filtersFor(List.of(a), nearestPeriods(periods, f))));
            r.set("b", level.build(this, filtersFor(List.of(b), nearestPeriods(periods, f))));
            return r;
        }
        List<Mention> use = new ArrayList<>(segs);
        use.addAll(rangeOrNearest(low, periods, f));
        if (f.unit == Figure.Unit.PERCENT && !level.isRatio() && (low.contains(" of ") || low.contains("share") || low.contains("made up") || low.contains("accounted for") || low.contains("took"))) {
            // a second measure after "of" makes it a ratio of two columns: "discounts were 3% of sales"
            String after = low.substring(Math.min(low.length(), f.end));
            List<Measure> second = measures(after);
            List<Measure> first = measures(low.substring(0, f.start));
            if (!second.isEmpty() && !first.isEmpty() && !second.get(0).column.equals(first.get(0).column)) {
                LevelSpec num = new LevelSpec("sum", first.get(0).table, first.get(0).column, null);
                LevelSpec den = new LevelSpec("sum", second.get(0).table, second.get(0).column, null);
                ObjectNode r = obj("ratio");
                r.set("of", num.build(this, filtersFor(segs, use)));
                r.set("to", den.build(this, filtersFor(segs, use)));
                r.put("percent", true);
                return r;
            }
            ObjectNode r = obj("share");
            r.set("part", level.build(this, filtersFor(use, use)));
            List<Mention> whole = use.stream().filter(Mention::period).toList();
            r.set("whole", level.build(this, filtersFor(whole, whole)));
            return r;
        }
        return level.build(this, filtersFor(use, use));
    }

    private static String window(String low, Figure f, int n) { return low.substring(Math.max(0, f.start - n), Math.min(low.length(), f.end + 5)); }

    /** what is being measured: an aggregate of one column, or a known ratio from the recipe library */
    static class LevelSpec {
        final String agg, table, column; final String lib;
        LevelSpec(String agg, String table, String column, String lib) { this.agg = agg; this.table = table; this.column = column; this.lib = lib; }
        boolean isRatio() { return lib != null; }

        JsonNode build(RuleWriter w, Map<String, Map<String, Object>> filters) {
            if (lib == null) return w.leaf(agg, table, column, filters);
            switch (lib) {
                case "gross_margin": {
                    String t = w.tableWith("cogs");
                    ObjectNode r = obj("ratio");
                    ObjectNode d = obj("diff");
                    d.set("a", w.leaf("sum", t, "revenue", filters)); d.set("b", w.leaf("sum", t, "cogs", filters));
                    r.set("of", d); r.set("to", w.leaf("sum", t, "revenue", filters)); r.put("percent", true);
                    return r;
                }
                case "operating_margin": {
                    String t = w.tableWith("opex");
                    ObjectNode d1 = obj("diff"); d1.set("a", w.leaf("sum", t, "revenue", filters)); d1.set("b", w.leaf("sum", t, "cogs", filters));
                    ObjectNode d2 = obj("diff"); d2.set("a", d1); d2.set("b", w.leaf("sum", t, "opex", filters));
                    ObjectNode r = obj("ratio"); r.set("of", d2); r.set("to", w.leaf("sum", t, "revenue", filters)); r.put("percent", true);
                    return r;
                }
                case "profit_margin": return ratio(w, "profit", "revenue", true, filters);
                case "conversion": return ratio(w, "signups", "clicks", true, filters);
                case "cost_per_signup": return ratio(w, "spend", "signups", false, filters);
                case "cost_per_click": return ratio(w, "spend", "clicks", false, filters);
                case "per_new_customer": return ratio(w, column, "new_customers", false, filters);
                case "per_customer": return ratio(w, column, "customers", false, filters);
                default: throw new RuntimeException("unknown library recipe " + lib);
            }
        }
        private static JsonNode ratio(RuleWriter w, String a, String b, boolean pct, Map<String, Map<String, Object>> filters) {
            String ta = w.tableWith(a), tb = w.tableWith(b, ta);
            if (ta == null || tb == null) throw new RuntimeException("sheets have no " + a + " or " + b);
            ObjectNode r = obj("ratio");
            r.set("of", w.leaf("sum", ta, a, filters)); r.set("to", w.leaf("sum", tb, b, filters));
            if (pct) r.put("percent", true);
            return r;
        }
    }

    private LevelSpec level(String low, Figure f) {
        if (low.contains("gross margin")) return new LevelSpec(null, null, null, "gross_margin");
        if (low.contains("operating margin")) return new LevelSpec(null, null, null, "operating_margin");
        if (low.contains("profit margin")) return new LevelSpec(null, null, null, "profit_margin");
        if (low.contains("conversion") || low.contains("of clicks into")) return new LevelSpec(null, null, null, "conversion");
        if (Pattern.compile("cost per sign-?up|sign-?up cost").matcher(low).find()) return new LevelSpec(null, null, null, "cost_per_signup");
        if (low.contains("cost per click")) return new LevelSpec(null, null, null, "cost_per_click");
        List<Measure> ms = measures(low);
        if (low.contains("per new customer")) {
            Measure m = ms.stream().filter(x -> !x.column.contains("customers")).findFirst().orElse(null);
            if (m != null) return new LevelSpec(null, null, m.column, "per_new_customer");
        }
        if (low.contains("per customer") || low.contains("each customer")) {
            Measure m = ms.stream().filter(x -> !x.column.contains("customers")).findFirst().orElse(null);
            if (m != null) return new LevelSpec(null, null, m.column, "per_customer");
        }
        String agg = "sum";
        if (low.contains("median")) agg = "median";
        else if (Pattern.compile("\\b(average|averaged|mean|averages)\\b").matcher(low).find()) agg = "avg";
        else if (Pattern.compile("\\b(largest|biggest|highest|most expensive|peak|peaked|best)\\b").matcher(low).find()) agg = "max";
        else if (Pattern.compile("\\b(smallest|lowest|cheapest|worst)\\b").matcher(low).find()) agg = "min";
        boolean countish = f.unit == Figure.Unit.NUMBER && Pattern.compile("\\b(orders|campaigns|times|number of|rows|transactions)\\b").matcher(low).find();
        if (f.unit == Figure.Unit.PERCENT && low.contains("of all orders") || (f.unit == Figure.Unit.PERCENT && low.contains("of orders"))) countish = true;
        // a count of rows unless the sentence names a numeric column that is itself a count (sign-ups, clicks)
        Measure top = ms.isEmpty() ? null : ms.get(0);
        if (countish && (top == null || top.column.equals("order_value") || top.column.equals("spend"))) {
            String t = store.tables.keySet().stream().filter(n -> low.contains(n.replaceAll("s$", ""))).findFirst()
                    .orElse(top != null ? top.table : store.tables.keySet().iterator().next());
            return new LevelSpec("count", t, null, null);
        }
        if (top == null) return null;
        return new LevelSpec(agg, top.table, top.column, null);
    }

    // ------------------------------------------------------------------ filters

    /** table -> (column -> value or list) ; every leaf takes the filters for its own table */
    private Map<String, Map<String, Object>> filtersFor(List<Mention> segs, List<Mention> periods) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        List<Mention> all = new ArrayList<>(segs);
        for (Mention p : periods) if (!all.contains(p)) all.add(p);
        // the same value may sit in several tables (Q3 in orders and customers): add for each
        for (Mention m : all) {
            for (SheetStore.Table t : store.tables.values()) {
                SheetStore.Column c = t.column(m.column);
                if (c == null) continue;
                boolean has = c.numeric || c.sampleValues.stream().anyMatch(v -> v.equalsIgnoreCase(m.value));
                if (!has) continue;
                Map<String, Object> f = out.computeIfAbsent(t.name, k -> new LinkedHashMap<>());
                Object v = c.numeric ? (Object) Double.valueOf(m.value) : m.value;
                if (f.containsKey(c.name) && !f.get(c.name).equals(v)) {
                    Object prev = f.get(c.name);
                    List<Object> list = prev instanceof List<?> l ? new ArrayList<>(l) : new ArrayList<>(List.of(prev));
                    if (!list.contains(v)) list.add(v);
                    f.put(c.name, list);
                } else f.put(c.name, v);
            }
        }
        return out;
    }

    private List<Mention> rangeOrNearest(String low, List<Mention> periods, Figure f) {
        if (periods.isEmpty()) return List.of();
        List<String> pv = orderedPeriods(periods);
        boolean range = pv.size() >= 2 && Pattern.compile("\\b(from|between)\\b").matcher(low).find();
        if (range) {
            // every value between the two named ones
            Mention first = pick(periods, pv.get(0));
            List<String> all = orderedValues(first.table, first.column);
            int a = indexOf(all, pv.get(0)), b = indexOf(all, pv.get(pv.size() - 1));
            List<Mention> out = new ArrayList<>();
            if (a >= 0 && b >= a) for (String v : all.subList(a, b + 1)) out.add(new Mention(first.table, first.column, v, -1, true));
            return out;
        }
        return nearestPeriods(periods, f);
    }

    private List<Mention> nearestPeriods(List<Mention> periods, Figure f) {
        if (periods.isEmpty()) return List.of();
        List<String> pv = distinctValues(periods);
        if (pv.size() == 1) return List.of(periods.get(0));
        // the period named closest to the figure, in the same clause if possible, preferring one after it ("$46 in Q3")
        Mention best = null; int bestD = Integer.MAX_VALUE;
        for (Mention m : periods) {
            int d = m.pos >= f.end ? m.pos - f.end : (f.start - m.pos) * 2;
            if (!sameClause(m.pos, f)) d += 1000;
            if (d < bestD) { bestD = d; best = m; }
        }
        return List.of(best);
    }

    private String sentence = "";
    private boolean sameClause(int pos, Figure f) {
        int a = Math.min(pos, f.start), b = Math.max(pos, f.end);
        if (a < 0 || b > sentence.length()) return false;
        String between = sentence.substring(a, b);
        return !between.contains(",") && !between.contains(";");
    }

    private List<String> distinctValues(List<Mention> ms) {
        List<String> v = new ArrayList<>();
        for (Mention m : ms.stream().sorted(Comparator.comparingInt(Mention::pos)).toList()) if (!v.contains(m.value)) v.add(m.value);
        return v;
    }

    private List<String> orderedPeriods(List<Mention> ms) {
        List<String> v = distinctValues(ms);
        if (ms.isEmpty()) return v;
        List<String> order = orderedValues(ms.get(0).table, ms.get(0).column);
        v.sort(Comparator.comparingInt(x -> indexOf(order, x)));
        return v;
    }

    private List<String> orderedValues(String table, String column) {
        SheetStore.Column c = store.tables.get(table).column(column);
        if (c.numeric) {
            List<String> out = new ArrayList<>();
            for (int y = c.min.intValue(); y <= c.max.intValue(); y++) out.add(String.valueOf(y));
            return out;
        }
        List<String> v = new ArrayList<>(c.sampleValues);
        if (v.stream().allMatch(x -> MONTH_ORDER.contains(x.toLowerCase(Locale.ROOT))))
            v.sort(Comparator.comparingInt(x -> MONTH_ORDER.indexOf(x.toLowerCase(Locale.ROOT))));
        return v;
    }

    private static int indexOf(List<String> l, String v) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).equalsIgnoreCase(v)) return i;
        return -1;
    }

    private String previous(List<Mention> periods, String to) {
        Mention m = pick(periods, to);
        List<String> order = orderedValues(m.table, m.column);
        int i = indexOf(order, to);
        if (i <= 0) throw new RuntimeException("no earlier period than " + to);
        return order.get(i - 1);
    }

    private Mention pick(List<Mention> ms, String value) {
        for (Mention m : ms) if (m.value.equalsIgnoreCase(value)) return m;
        Mention any = ms.get(0);
        return new Mention(any.table, any.column, value, -1, any.period);
    }

    JsonNode leaf(String op, String table, String column, Map<String, Map<String, Object>> filters) {
        Map<String, Object> w = filters.getOrDefault(table, Map.of());
        return RecipeRunner.leafNode(op, table, column, w);
    }

    static ObjectNode obj(String op) { return RecipeRunner.JSON.createObjectNode().put("op", op); }
}
