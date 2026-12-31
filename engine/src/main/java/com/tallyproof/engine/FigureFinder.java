package com.tallyproof.engine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the numbers in a sentence and works out what they mean as written:
 * the unit, the scale word (k, million, lakh...), and how much rounding the writer allowed.
 * This is plain code; it is used by the rule-based writer and to read figures named by an AI.
 */
public class FigureFinder {

    // a minus sign counts only when it isn't joining two numbers (2025-26, 10-12%) or part of a word
    private static final Pattern NUM = Pattern.compile(
        "(?<cur>[$€£₹]|Rs\\.?\\s?|USD\\s?|EUR\\s?|INR\\s?|GBP\\s?)?" +
        "(?<neg>(?<![\\p{Alnum}.,])[-−–])?" +
        "(?<cur2>[$€£₹])?" +
        "(?<num>(?:\\d{1,3}(?:,\\d{2})+,\\d{3}|\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)" +
        "(?<suf>\\s?(?:%|percent(?:age points)?\\b|per cent\\b|pp\\b|points\\b|percentage points\\b|" +
        "k\\b|K\\b|M\\b|m\\b|mn\\b|Mn\\b|bn\\b|B\\b|million\\b|billion\\b|thousand\\b|lakh\\b|lakhs\\b|crore\\b|crores\\b|cr\\b|Cr\\b))?");

    /** dates and times written with digits: 2026-06-12, 12/06/2026, 2025-26, 10:30 */
    private static final Pattern DATEISH = Pattern.compile("\\d{4}-\\d{1,2}(-\\d{1,2})?|\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}|\\d{1,2}:\\d{2}(:\\d{2})?");
    private static final Pattern AT_LEAST = Pattern.compile("(?i)(more than|over|above|at least|exceeding|upwards of|in excess of|no less than|>=?|\\+)\\s*$");
    private static final Pattern AT_MOST = Pattern.compile("(?i)(less than|under|below|at most|no more than|fewer than|up to|<=?)\\s*$");
    private static final Pattern ABOUT = Pattern.compile("(?i)(about|around|roughly|nearly|almost|approximately|approx\\.?|some|close to|circa|c\\.|~|an estimated|estimated|just over|just under)\\s*$");

    private static final Pattern RISE = Pattern.compile("\\b(rose|rise|rising|grew|grow|growth|up|increased?|increasing|gained?|jumped?|climbed?|higher|improved?|widened|expanded|surged?|soared?|rebounded|advanced|above)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FALL = Pattern.compile("\\b(fell|fall|falling|dropped|drop|down|declined?|declining|decreased?|decreasing|shrank|shrink|lower|slipped|slid|narrowed|worsened|contracted|slumped|plunged?|plummeted|tumbled|dipped|sank|eased|below|less)\\b", Pattern.CASE_INSENSITIVE);

    public List<Figure> find(int sentenceIndex, String s) {
        List<Figure> out = new ArrayList<>();
        Matcher m = NUM.matcher(s);
        int prevEnd = 0;
        while (m.find()) {
            String cur = m.group("cur") != null ? m.group("cur") : m.group("cur2");
            String num = m.group("num");
            String suf = m.group("suf") == null ? "" : m.group("suf").trim();
            int start = m.start(), end = m.end();
            // skip numbers glued to letters (Q3, FY2026, H1) or part of a date/ID
            if (start > 0 && Character.isLetter(s.charAt(start - 1))) continue;
            if (end < s.length() && suf.isEmpty() && Character.isLetter(s.charAt(end))) continue;
            if (inDateOrTime(s, m.start("num"), m.end("num"))) continue;
            if (cur == null && suf.isEmpty()) {
                String plain = num.replace(",", "");
                if (plain.matches("(19|20)\\d\\d")) continue;           // a year
                if (isDayOfMonth(s, start, end, plain)) continue;      // "12 March"
            }
            Figure f = parse(sentenceIndex, s, start, end, cur, m.group("neg") != null, num, suf, prevEnd);
            prevEnd = end;
            if (f != null) out.add(f);
        }
        return out;
    }

    /** is the number at [a,b) part of a date or a time like 2026-06-12, 12/06/2026 or 10:30? */
    private boolean inDateOrTime(String s, int a, int b) {
        int x = a, y = b;
        while (x > 0 && "0123456789/:-.".indexOf(s.charAt(x - 1)) >= 0) x--;
        while (y < s.length() && "0123456789/:-.".indexOf(s.charAt(y)) >= 0) y++;
        String tok = s.substring(x, y).replaceAll("[.\\-/:]+$", "");
        if (tok.equals(s.substring(a, b))) return false;
        return DATEISH.matcher(tok).matches();
    }

    private boolean isDayOfMonth(String s, int start, int end, String plain) {
        String after = s.substring(end).trim().toLowerCase(Locale.ROOT);
        String before = s.substring(0, start).trim().toLowerCase(Locale.ROOT);
        String months = "(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)";
        return plain.length() <= 2 && (after.matches(months + ".*") || before.matches(".*" + months + "[a-z]*"));
    }

    /** Parse one figure given its exact written text, e.g. from an AI's answer. */
    public Figure parseText(int sentenceIndex, String sentence, String writtenText) {
        int at = sentence.indexOf(writtenText);
        if (at < 0) return null;
        Matcher m = NUM.matcher(writtenText.trim());
        if (!m.lookingAt()) return null;
        String suf = m.group("suf") == null ? "" : m.group("suf").trim();
        int prevEnd = 0;
        for (Figure other : find(sentenceIndex, sentence)) if (other.end <= at) prevEnd = Math.max(prevEnd, other.end);
        String cur = m.group("cur") != null ? m.group("cur") : m.group("cur2");
        boolean neg = m.group("neg") != null && (at == 0 || !Character.isLetterOrDigit(sentence.charAt(at - 1)));
        return parse(sentenceIndex, sentence, at, at + writtenText.length(), cur, neg, m.group("num"), suf, prevEnd);
    }

    private Figure parse(int si, String s, int start, int end, String cur, boolean neg, String num, String suf, int prevEnd) {
        Figure f = new Figure();
        f.sentence = si;
        f.start = start; f.end = end;
        f.text = s.substring(start, end).trim();
        String digits = num.replace(",", "");
        BigDecimal v = new BigDecimal(digits);
        if (neg) v = v.negate();
        int decimals = Math.max(0, v.scale());
        BigDecimal scale = BigDecimal.ONE;
        String sl = suf.toLowerCase(Locale.ROOT);
        switch (sl) {
            case "%", "percent", "per cent" -> f.unit = Figure.Unit.PERCENT;
            case "pp", "points", "percentage points" -> f.unit = Figure.Unit.POINTS;
            case "k", "thousand" -> scale = new BigDecimal("1000");
            case "m", "million", "mn" -> scale = new BigDecimal("1000000");
            case "bn", "b", "billion" -> scale = new BigDecimal("1000000000");
            case "lakh", "lakhs" -> scale = new BigDecimal("100000");
            case "crore", "crores", "cr" -> scale = new BigDecimal("10000000");
            default -> { }
        }
        // "percentage points" may be written after "%": "3.5 percentage points" handled above
        if (cur != null && !cur.isBlank()) f.unit = Figure.Unit.MONEY;
        // "m" right after a plain number with no currency is ambiguous (metres); treat as million only with currency or capital M
        if (sl.equals("m") && f.unit != Figure.Unit.MONEY && !suf.equals("M")) scale = BigDecimal.ONE;
        f.value = v.multiply(scale);
        f.halfStep = BigDecimal.ONE.movePointLeft(decimals).multiply(scale).divide(new BigDecimal(2));

        // "more than 300", "under 5%", "about ₹40 lakh"
        String before = s.substring(Math.max(prevEnd, Math.max(0, start - 30)), start)
                .replaceAll("(?i)\\b(add(s|ed)?|sum(s|med)?|came|comes|come|total(s|led|ed)?|amount(s|ed)?)\\s+up\\s+to\\s*$", " equal to ");
        if (AT_LEAST.matcher(before).find()) f.bound = Figure.Bound.AT_LEAST;
        else if (AT_MOST.matcher(before).find()) f.bound = Figure.Bound.AT_MOST;
        else if (ABOUT.matcher(before).find()) f.bound = Figure.Bound.ABOUT;

        // direction words just before the number: "fell 4%", "down 2.1 points"
        if (f.unit == Figure.Unit.PERCENT || f.unit == Figure.Unit.POINTS) {
            String[] words = s.substring(prevEnd, start).trim().split("\\s+");
            String window = String.join(" ", java.util.Arrays.copyOfRange(words, Math.max(0, words.length - 4), words.length))
                    .replaceAll("(?i)made up|up to|ended up", "");
            int r = lastMatch(RISE, window), d = lastMatch(FALL, window);
            boolean level = Pattern.compile("\\b(from|to|at|of|reached)\\b", Pattern.CASE_INSENSITIVE).matcher(window).find();
            if (!level && (r >= 0 || d >= 0)) f.signHint = r > d ? 1 : -1;
            if (f.signHint == 0) {
                // the direction can also come right after: "2.8% higher than", "0.9 points lower"
                String[] next = s.substring(end).trim().split("\\s+");
                String after = String.join(" ", java.util.Arrays.copyOfRange(next, 0, Math.min(2, next.length)));
                after = after.replaceAll("(?i)^(percentage points?|points?|pp)\\b", "").trim();
                int r2 = lastMatch(RISE, after), d2 = lastMatch(FALL, after);
                if (r2 >= 0 || d2 >= 0) f.signHint = (r2 >= 0 && (d2 < 0 || r2 < d2)) ? 1 : -1;
            }
            if (f.signHint != 0 && f.value.signum() > 0) f.value = f.value.multiply(BigDecimal.valueOf(f.signHint));
        }
        return f;
    }

    private int lastMatch(Pattern p, String w) {
        Matcher m = p.matcher(w);
        int last = -1;
        while (m.find()) last = m.start();
        return last;
    }
}
