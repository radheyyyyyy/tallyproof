package com.tallyproof.recipe;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Iterator;
import java.util.Map;

/** Says a recipe in plain words, for the results screen and proof pages. */
public class RecipeWords {
    public static String say(JsonNode r) {
        if (r == null || r.isNull()) return "no recipe";
        String op = r.path("op").asText();
        switch (op) {
            case "ratio": return "(" + say(r.get("of")) + ") ÷ (" + say(r.get("to")) + ")" + (r.path("percent").asBoolean(false) ? " × 100" : "");
            case "share": return "share of (" + say(r.get("part")) + ") in (" + say(r.get("whole")) + "), as %";
            case "pct_change": return "% change from (" + say(r.get("from")) + ") to (" + say(r.get("to")) + ")";
            case "pp_change": return "change in points from (" + say(r.get("from")) + ") to (" + say(r.get("to")) + ")";
            case "diff": return "(" + say(r.get("a")) + ") minus (" + say(r.get("b")) + ")";
            case "cagr": return "yearly compound growth over " + r.path("years").asText() + " years from (" + say(r.get("from")) + ") to (" + say(r.get("to")) + ")";
            case "add": {
                StringBuilder b = new StringBuilder();
                for (JsonNode i : r.path("items")) b.append(b.length() == 0 ? "" : " + ").append("(").append(say(i)).append(")");
                return b.toString();
            }
            default: {
                String what = switch (op) {
                    case "avg" -> "average"; case "count" -> "number of rows"; case "count_distinct" -> "number of different";
                    case "value" -> "the single value"; default -> op;
                };
                StringBuilder b = new StringBuilder(what);
                if (r.has("column")) b.append(" of ").append(r.path("table").asText()).append(".").append(r.path("column").asText());
                else b.append(" in ").append(r.path("table").asText());
                JsonNode w = r.get("where");
                if (w != null && w.isObject() && !w.isEmpty()) {
                    b.append(" where ");
                    boolean first = true;
                    for (Iterator<Map.Entry<String, JsonNode>> it = w.fields(); it.hasNext(); ) {
                        Map.Entry<String, JsonNode> e = it.next();
                        b.append(first ? "" : " and ").append(e.getKey()).append(" ");
                        JsonNode v = e.getValue();
                        if (v.isArray()) {
                            StringBuilder l = new StringBuilder();
                            for (JsonNode x : v) l.append(l.length() == 0 ? "" : ", ").append(x.asText());
                            b.append("is one of ").append(l);
                        } else if (v.isObject()) b.append(v.toString());
                        else b.append("= ").append(v.asText());
                        first = false;
                    }
                }
                return b.toString();
            }
        }
    }
}
