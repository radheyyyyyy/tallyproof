package com.tallyproof.engine;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes the number the sheets give in the same style as the figure it replaces:
 * "₹42.6 lakh" stays in lakh with one decimal, "$4,830,000" keeps its commas, "12%" stays a percent.
 * It is a suggestion for the person to read, never applied to their file by itself.
 */
public class Corrector {
    private static final Pattern NUM = Pattern.compile("(?<neg>[-−–])?(?<cur2>[$€£₹])?(?<num>(?:\\d{1,3}(?:,\\d{2})+,\\d{3}|\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)");
    private static final Pattern INDIAN = Pattern.compile("\\d{1,3}(?:,\\d{2})+,\\d{3}(?:\\.\\d+)?");

    /** the figure's text with its number swapped for the one the sheets give, or null if it can't be written */
    public static String suggest(Figure f, BigDecimal computed, JsonNode recipe) {
        if (f == null || f.text == null || computed == null || f.value == null) return null;
        Matcher m = NUM.matcher(f.text);
        if (!m.find()) return null;
        String num = m.group("num");
        BigDecimal written = new BigDecimal(num.replace(",", ""));
        BigDecimal scale = written.signum() == 0 ? BigDecimal.ONE : f.value.abs().divide(written, MathContext.DECIMAL64);
        if (scale.signum() == 0) scale = BigDecimal.ONE;
        BigDecimal shown = computed.divide(scale, MathContext.DECIMAL64);
        // a change written with a direction word ("fell 4%") or a plain change keeps its size only
        boolean sizeOnly = f.signHint != 0 || (recipe != null && Checker.isChange(recipe) && f.signHint == 0);
        boolean negative = !sizeOnly && shown.signum() < 0;
        shown = shown.abs();
        int decimals = Math.max(0, written.scale());
        BigDecimal r = shown.setScale(decimals, RoundingMode.HALF_UP);
        while (r.signum() == 0 && shown.signum() != 0 && decimals < 4) { decimals++; r = shown.setScale(decimals, RoundingMode.HALF_UP); }
        String digits;
        if (INDIAN.matcher(num).matches()) digits = indian(r);
        else if (num.contains(",")) digits = western(r);
        else digits = r.toPlainString();
        String sign = negative ? (m.group("neg") != null ? m.group("neg") : "-") : "";
        String cur2 = m.group("cur2") == null ? "" : m.group("cur2");
        return f.text.substring(0, m.start()) + sign + cur2 + digits + f.text.substring(m.end());
    }

    /** the sentence with the figure at [start,end) replaced */
    public static String inSentence(String sentence, Figure f, String replacement) {
        if (sentence == null || replacement == null || f.start < 0 || f.end > sentence.length() || f.start >= f.end) return null;
        if (!sentence.substring(f.start, f.end).trim().equals(f.text)) {
            int at = sentence.indexOf(f.text);
            if (at < 0) return null;
            return sentence.substring(0, at) + replacement + sentence.substring(at + f.text.length());
        }
        return sentence.substring(0, f.start) + replacement + sentence.substring(f.end);
    }

    static String western(BigDecimal v) {
        String p = v.toPlainString();
        int dot = p.indexOf('.');
        String whole = dot < 0 ? p : p.substring(0, dot), frac = dot < 0 ? "" : p.substring(dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) b.append(',');
            b.append(whole.charAt(i));
        }
        return b + frac;
    }

    /** 4263139 -> 42,63,139 */
    static String indian(BigDecimal v) {
        String p = v.toPlainString();
        int dot = p.indexOf('.');
        String whole = dot < 0 ? p : p.substring(0, dot), frac = dot < 0 ? "" : p.substring(dot);
        if (whole.length() <= 3) return whole + frac;
        String last3 = whole.substring(whole.length() - 3), rest = whole.substring(0, whole.length() - 3);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < rest.length(); i++) {
            if (i > 0 && (rest.length() - i) % 2 == 0) b.append(',');
            b.append(rest.charAt(i));
        }
        return b + "," + last3 + frac;
    }
}
