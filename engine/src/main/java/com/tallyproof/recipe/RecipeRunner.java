package com.tallyproof.recipe;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.io.SheetStore;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;

/**
 * Runs a recipe against the loaded sheets. A recipe is a small JSON tree built only from the
 * allowed operations below; table and column names are checked against the sheet map, and every
 * value goes into the query as a parameter, so text inside a file can never become a command.
 *
 * Leaf ops  : sum, avg, median, min, max, count, count_distinct, value  {table, column, where}
 * Combining : ratio{of,to,percent?}, share{part,whole}, pct_change{from,to}, pp_change{from,to},
 *             diff{a,b}, add{items:[...]}, cagr{from,to,years}
 */
public class RecipeRunner {
    public static final Set<String> LEAF = Set.of("sum", "avg", "median", "min", "max", "count", "count_distinct", "value");
    public static final Set<String> COMBINE = Set.of("ratio", "share", "pct_change", "pp_change", "diff", "add", "cagr");
    private static final MathContext MC = MathContext.DECIMAL128;
    public static final ObjectMapper JSON = new ObjectMapper();

    private final SheetStore store;
    /** for the likely-cause search only: count the rows labelled Total as well */
    public boolean keepTotals = false;
    /** cells used by the last run, for the proof record */
    public final List<String> trail = new ArrayList<>();

    public RecipeRunner(SheetStore store) { this.store = store; }

    /** a recipe may nest at most this deep and hold at most this many parts, so a typed-in recipe can't overload the server */
    public static final int MAX_DEPTH = 12, MAX_NODES = 200, MAX_IN_VALUES = 500;

    public BigDecimal run(JsonNode r) throws RecipeError {
        int[] nodes = {0};
        check(r, 0, nodes);
        return eval(r);
    }

    private static void check(JsonNode n, int depth, int[] nodes) throws RecipeError {
        if (n == null || !n.isContainerNode()) return;
        if (depth > MAX_DEPTH) throw new RecipeError("recipe is nested too deeply");
        if (++nodes[0] > MAX_NODES) throw new RecipeError("recipe is too big");
        if (n.isArray() && n.size() > MAX_IN_VALUES) throw new RecipeError("list is too long");
        for (JsonNode c : n) check(c, depth + 1, nodes);
    }

    private BigDecimal eval(JsonNode r) throws RecipeError {
        if (r == null || !r.isObject()) throw new RecipeError("no recipe");
        String op = text(r, "op");
        if (LEAF.contains(op)) return leaf(op, r);
        switch (op) {
            case "ratio": {
                BigDecimal a = eval(r.get("of")), b = eval(r.get("to"));
                BigDecimal v = div(a, b);
                return r.path("percent").asBoolean(false) ? v.multiply(BigDecimal.valueOf(100)) : v;
            }
            case "share": return div(eval(r.get("part")), eval(r.get("whole"))).multiply(BigDecimal.valueOf(100));
            case "pct_change": {
                BigDecimal a = eval(r.get("from")), b = eval(r.get("to"));
                // costs or losses kept as minus numbers: "costs rose 12%" means the size grew, so compare sizes
                if (a.signum() < 0 && b.signum() < 0) { a = a.abs(); b = b.abs(); }
                return div(b.subtract(a), a.abs()).multiply(BigDecimal.valueOf(100));
            }
            case "pp_change": case "diff": {
                BigDecimal a = eval(r.get(op.equals("diff") ? "a" : "from")), b = eval(r.get(op.equals("diff") ? "b" : "to"));
                return op.equals("diff") ? a.subtract(b) : b.subtract(a);
            }
            case "add": {
                BigDecimal s = BigDecimal.ZERO;
                JsonNode items = r.get("items");
                if (items == null || !items.isArray() || items.isEmpty()) throw new RecipeError("add needs items");
                for (JsonNode i : items) s = s.add(eval(i));
                return s;
            }
            case "cagr": {
                BigDecimal a = eval(r.get("from")), b = eval(r.get("to"));
                double years = r.path("years").asDouble(0);
                if (years <= 0) throw new RecipeError("cagr needs years > 0");
                if (a.signum() <= 0 || b.signum() < 0) throw new RecipeError("cagr needs positive values");
                double g = Math.pow(b.doubleValue() / a.doubleValue(), 1.0 / years) - 1.0;
                return new BigDecimal(g * 100, MC);
            }
            default: throw new RecipeError("operation not allowed: " + op);
        }
    }

    private BigDecimal div(BigDecimal a, BigDecimal b) throws RecipeError {
        if (b.signum() == 0) throw new RecipeError("division by zero");
        return a.divide(b, MC);
    }

    private BigDecimal leaf(String op, JsonNode r) throws RecipeError {
        String tn = text(r, "table");
        SheetStore.Table t = store.tables.get(tn == null ? "" : tn.toLowerCase(Locale.ROOT));
        if (t == null) throw new RecipeError("no table named " + tn);
        SheetStore.Column col = null;
        if (!op.equals("count")) {
            String cn = text(r, "column");
            col = t.column(cn == null ? "" : cn);
            if (col == null) throw new RecipeError("no column " + cn + " in " + t.name);
            if (!col.numeric && !op.equals("count_distinct")) throw new RecipeError("column " + col.name + " is not a number");
        }
        List<Object> params = new ArrayList<>();
        String where = whereSql(t, r.get("where"), params);
        // rows labelled "Total" repeat the rows above them: leave them out of sums and averages,
        // unless the recipe asks for that row by name
        if (t.totalRows > 0 && !keepTotals && !op.equals("value") && !namesTotal(r.get("where"))) {
            where = (where.isEmpty() ? " WHERE " : where + " AND ") + "NOT \"" + SheetStore.TOTAL_COL + "\"";
        }
        String c = col == null ? null : "\"" + col.name + "\"";
        String sql = switch (op) {
            case "sum" -> "SELECT sum(" + c + "), count(" + c + ") FROM \"" + t.name + "\"" + where;
            case "avg" -> "SELECT sum(" + c + "), count(" + c + ") FROM \"" + t.name + "\"" + where;
            case "min" -> "SELECT min(" + c + "), count(" + c + ") FROM \"" + t.name + "\"" + where;
            case "max" -> "SELECT max(" + c + "), count(" + c + ") FROM \"" + t.name + "\"" + where;
            case "count" -> "SELECT count(*), count(*) FROM \"" + t.name + "\"" + where;
            case "count_distinct" -> "SELECT count(DISTINCT " + c + "), count(" + c + ") FROM \"" + t.name + "\"" + where;
            case "median", "value" -> "SELECT " + c + " FROM \"" + t.name + "\"" + where + (where.isEmpty() ? " WHERE " : " AND ") + c + " IS NOT NULL ORDER BY " + c;
            default -> throw new RecipeError("bad op");
        };
        try (PreparedStatement ps = store.db.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            ResultSet rs = ps.executeQuery();
            if (op.equals("median") || op.equals("value")) {
                List<BigDecimal> vals = new ArrayList<>();
                while (rs.next()) vals.add(rs.getBigDecimal(1));
                if (vals.isEmpty()) throw new RecipeError("no rows match " + describeWhere(r));
                if (op.equals("value")) {
                    if (vals.size() > 1) throw new RecipeError(vals.size() + " rows match, expected one: " + describeWhere(r));
                    trail.add(t.name + "." + col.name + describeWhere(r));
                    return vals.get(0);
                }
                trail.add("median of " + vals.size() + " cells " + t.name + "." + col.name + describeWhere(r));
                int n = vals.size();
                return n % 2 == 1 ? vals.get(n / 2) : vals.get(n / 2 - 1).add(vals.get(n / 2)).divide(BigDecimal.valueOf(2), MC);
            }
            rs.next();
            BigDecimal v = rs.getBigDecimal(1);
            long n = rs.getLong(2);
            if (n == 0 && !op.equals("count")) throw new RecipeError("no rows match " + describeWhere(r));
            if (op.equals("count") && n == 0) throw new RecipeError("no rows match " + describeWhere(r));
            trail.add(op + " of " + n + " cells " + t.name + (col == null ? "" : "." + col.name) + describeWhere(r));
            if (op.equals("avg")) return v.divide(BigDecimal.valueOf(n), MC);
            return v;
        } catch (java.sql.SQLException e) {
            throw new RecipeError("query failed: " + e.getMessage());
        }
    }

    /** The rows one part of a recipe reads, for the "rows used" view. */
    public static class Part {
        public String role;            // where this part sits in the recipe, in plain words ("" for a single part)
        public String words;           // the part in plain words
        public String table, column;   // the column summed, averaged or read (null for a row count)
        public List<String> headers = new ArrayList<>();
        public List<List<String>> rows = new ArrayList<>();
        public int total;              // how many rows match, even when only the first few are listed
        public int leftOutTotals;      // rows labelled Total that were left out
        public List<String> shownColumns = new ArrayList<>(); // recipe names of the columns listed, in order
        public int hiddenColumns;      // columns of a wide sheet that were not listed
    }

    private static final Map<String, String[]> ROLES = Map.of(
            "ratio", new String[]{"of", "Top of the division", "to", "Divided by"},
            "share", new String[]{"part", "The part", "whole", "The whole"},
            "pct_change", new String[]{"from", "Before", "to", "After"},
            "pp_change", new String[]{"from", "Before", "to", "After"},
            "cagr", new String[]{"from", "Start", "to", "End"},
            "diff", new String[]{"a", "First amount", "b", "Taken away"});

    /** the rows view stays small enough for a free server: at most this many parts, columns and cells per part */
    public static final int MAX_PARTS = 8, MAX_SHOWN_COLUMNS = 40, MAX_CELLS_PER_PART = 3000;

    /** Every leaf of a recipe with the rows it reads, at most {@code limit} rows each. */
    public List<Part> rowsUsed(JsonNode r, int limit) throws RecipeError {
        int[] nodes = {0};
        check(r, 0, nodes);
        List<Part> out = new ArrayList<>();
        collect(r, "", out, limit);
        return out;
    }

    private void collect(JsonNode r, String role, List<Part> out, int limit) throws RecipeError {
        if (r == null || !r.isObject()) throw new RecipeError("no recipe");
        if (out.size() >= MAX_PARTS) return;
        String op = text(r, "op");
        if (LEAF.contains(op)) { Part p = leafRows(op, r, limit); p.role = role; out.add(p); return; }
        if ("add".equals(op)) {
            int i = 1;
            for (JsonNode it : r.path("items")) collect(it, join(role, "Item " + (i++)), out, limit);
            return;
        }
        String[] roles = ROLES.get(op);
        if (roles == null) throw new RecipeError("operation not allowed: " + op);
        collect(r.get(roles[0]), join(role, roles[1]), out, limit);
        collect(r.get(roles[2]), join(role, roles[3]), out, limit);
    }

    private static String join(String a, String b) { return a.isEmpty() ? b : a + ", " + b; }

    private Part leafRows(String op, JsonNode r, int limit) throws RecipeError {
        String tn = text(r, "table");
        SheetStore.Table t = store.tables.get(tn == null ? "" : tn.toLowerCase(Locale.ROOT));
        if (t == null) throw new RecipeError("no table named " + tn);
        Part p = new Part();
        p.table = t.name;
        p.words = RecipeWords.say(r);
        if (!op.equals("count")) {
            SheetStore.Column col = t.column(text(r, "column") == null ? "" : text(r, "column"));
            if (col == null) throw new RecipeError("no column " + text(r, "column") + " in " + t.name);
            p.column = col.name;
        }
        List<Object> params = new ArrayList<>();
        String where = whereSql(t, r.get("where"), params);
        boolean dropTotals = t.totalRows > 0 && !op.equals("value") && !namesTotal(r.get("where"));
        // a wide sheet shows its first columns, always with the column used and the ones the filters read
        List<SheetStore.Column> shown = new ArrayList<>();
        Set<String> must = new HashSet<>();
        if (p.column != null) must.add(p.column.toLowerCase(Locale.ROOT));
        JsonNode w = r.get("where");
        if (w != null && w.isObject()) w.fieldNames().forEachRemaining(k -> must.add(k.toLowerCase(Locale.ROOT)));
        for (SheetStore.Column c : t.columns) if (must.contains(c.name.toLowerCase(Locale.ROOT))) shown.add(c);
        for (SheetStore.Column c : t.columns) if (shown.size() < MAX_SHOWN_COLUMNS && !shown.contains(c)) shown.add(c);
        shown.sort(Comparator.comparingInt(t.columns::indexOf));
        p.shownColumns = shown.stream().map(c -> c.name).toList();
        p.hiddenColumns = t.columns.size() - shown.size();
        String cols = String.join(", ", shown.stream().map(c -> "\"" + c.name + "\"").toList());
        for (SheetStore.Column c : shown) p.headers.add(c.header);
        limit = Math.max(1, Math.min(limit, MAX_CELLS_PER_PART / Math.max(1, shown.size())));
        String base = " FROM \"" + t.name + "\"" + where;
        String filter = dropTotals ? (where.isEmpty() ? " WHERE " : " AND ") + "NOT \"" + SheetStore.TOTAL_COL + "\"" : "";
        try {
            try (PreparedStatement ps = store.db.prepareStatement("SELECT count(*)" + base + filter)) {
                for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                ResultSet rs = ps.executeQuery(); rs.next(); p.total = rs.getInt(1);
            }
            if (dropTotals) try (PreparedStatement ps = store.db.prepareStatement("SELECT count(*)" + base
                    + (where.isEmpty() ? " WHERE " : " AND ") + "\"" + SheetStore.TOTAL_COL + "\"")) {
                for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                ResultSet rs = ps.executeQuery(); rs.next(); p.leftOutTotals = rs.getInt(1);
            }
            try (PreparedStatement ps = store.db.prepareStatement("SELECT " + cols + base + filter + " LIMIT " + Math.max(1, Math.min(limit, 500)))) {
                for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                ResultSet rs = ps.executeQuery();
                int n = shown.size();
                while (rs.next()) {
                    List<String> row = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        Object o = rs.getObject(i);
                        String v = o == null ? "" : (o instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : o.toString());
                        row.add(v.length() > 200 ? v.substring(0, 200) + "…" : v);
                    }
                    p.rows.add(row);
                }
            }
        } catch (java.sql.SQLException e) { throw new RecipeError("query failed: " + e.getMessage()); }
        return p;
    }

    private static boolean namesTotal(JsonNode w) {
        if (w == null || !w.isObject()) return false;
        for (JsonNode v : w) {
            if (v.isTextual() && v.asText().trim().toLowerCase(Locale.ROOT).matches("((grand|sub)[\\s-]*)?totals?:?")) return true;
            if (v.isArray()) for (JsonNode x : v) if (x.isTextual() && x.asText().trim().toLowerCase(Locale.ROOT).matches("((grand|sub)[\\s-]*)?totals?:?")) return true;
        }
        return false;
    }

    private String whereSql(SheetStore.Table t, JsonNode w, List<Object> params) throws RecipeError {
        if (w == null || w.isNull() || w.isEmpty()) return "";
        if (!w.isObject()) throw new RecipeError("where must be an object");
        List<String> parts = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = w.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            SheetStore.Column col = t.column(e.getKey());
            if (col == null) throw new RecipeError("no column " + e.getKey() + " in " + t.name);
            String c = "\"" + col.name + "\"";
            JsonNode v = e.getValue();
            if (v.isArray()) {
                List<String> qs = new ArrayList<>();
                for (JsonNode x : v) { qs.add("?"); params.add(param(col, x)); }
                parts.add((col.numeric ? c : "lower(trim(" + c + "))") + " IN (" + String.join(",", qs) + ")");
            } else if (v.isObject()) {
                for (Iterator<Map.Entry<String, JsonNode>> i2 = v.fields(); i2.hasNext(); ) {
                    Map.Entry<String, JsonNode> cmp = i2.next();
                    String sym = switch (cmp.getKey()) {
                        case "gt" -> ">"; case "gte" -> ">="; case "lt" -> "<"; case "lte" -> "<="; case "ne" -> "<>";
                        default -> throw new RecipeError("comparison not allowed: " + cmp.getKey());
                    };
                    if (!col.numeric) throw new RecipeError("comparison on text column " + col.name);
                    parts.add(c + " " + sym + " ?");
                    params.add(param(col, cmp.getValue()));
                }
            } else {
                parts.add((col.numeric ? c : "lower(trim(" + c + "))") + " = ?");
                params.add(param(col, v));
            }
        }
        return " WHERE " + String.join(" AND ", parts);
    }

    private Object param(SheetStore.Column col, JsonNode v) throws RecipeError {
        if (col.numeric) {
            BigDecimal b = SheetStore.toNumber(v.asText());
            if (b == null) throw new RecipeError("not a number for " + col.name + ": " + v.asText());
            return b;
        }
        return v.asText().trim().toLowerCase(Locale.ROOT);
    }

    private static String describeWhere(JsonNode r) {
        JsonNode w = r.get("where");
        return (w == null || w.isEmpty()) ? "" : " where " + w.toString();
    }

    private static String text(JsonNode r, String f) {
        JsonNode n = r.get(f);
        return n == null || n.isNull() ? null : n.asText();
    }

    public static ObjectNode leafNode(String op, String table, String column, Map<String, Object> where) {
        ObjectNode n = JSON.createObjectNode();
        n.put("op", op).put("table", table);
        if (column != null) n.put("column", column);
        if (where != null && !where.isEmpty()) n.set("where", JSON.valueToTree(where));
        return n;
    }

    public static BigDecimal round(BigDecimal v, int scale) { return v.setScale(scale, RoundingMode.HALF_UP); }
}
