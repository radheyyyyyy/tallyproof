package com.tallyproof.testkit;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** Tiny in-memory table used by the test generator to work out the true values on its own (not via the engine). */
public class Data {
    public final String name;
    public final List<String> cols;
    public final List<Map<String, Object>> rows = new ArrayList<>();

    public Data(String name, String... cols) { this.name = name; this.cols = List.of(cols); }

    public void add(Object... vals) {
        Map<String, Object> r = new LinkedHashMap<>();
        for (int i = 0; i < cols.size(); i++) r.put(cols.get(i), vals[i]);
        rows.add(r);
    }

    public List<Double> vals(String col, Predicate<Map<String, Object>> p) {
        List<Double> out = new ArrayList<>();
        for (Map<String, Object> r : rows) if (p.test(r)) out.add(((Number) r.get(col)).doubleValue());
        return out;
    }

    public static Predicate<Map<String, Object>> eq(String col, Object v) { return r -> Objects.equals(r.get(col), v); }
    public static Predicate<Map<String, Object>> all() { return r -> true; }
    public static Predicate<Map<String, Object>> in(String col, Collection<?> v) { return r -> v.contains(r.get(col)); }

    public double sum(String c, Predicate<Map<String, Object>> p) { return vals(c, p).stream().mapToDouble(x -> x).sum(); }
    public double count(Predicate<Map<String, Object>> p) { return rows.stream().filter(p).count(); }
    public double avg(String c, Predicate<Map<String, Object>> p) { List<Double> v = vals(c, p); return sum(c, p) / v.size(); }
    public double max(String c, Predicate<Map<String, Object>> p) { return vals(c, p).stream().mapToDouble(x -> x).max().orElseThrow(); }
    public double min(String c, Predicate<Map<String, Object>> p) { return vals(c, p).stream().mapToDouble(x -> x).min().orElseThrow(); }
    public double median(String c, Predicate<Map<String, Object>> p) {
        List<Double> v = vals(c, p); Collections.sort(v);
        int n = v.size();
        return n % 2 == 1 ? v.get(n / 2) : (v.get(n / 2 - 1) + v.get(n / 2)) / 2;
    }
    public double one(String c, Predicate<Map<String, Object>> p) {
        List<Double> v = vals(c, p);
        if (v.size() != 1) throw new IllegalStateException("expected one row");
        return v.get(0);
    }
    public double sumOf(ToDoubleFunction<Map<String, Object>> f, Predicate<Map<String, Object>> p) {
        return rows.stream().filter(p).mapToDouble(f).sum();
    }
}
