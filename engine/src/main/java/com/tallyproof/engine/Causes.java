package com.tallyproof.engine;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Likely reasons a figure is wrong when no nearby recipe explains it: a slip in the digits,
 * the wrong unit, the sign the other way round, or rounding. Plain words, for the person reading.
 */
public class Causes {
    private static final MathContext MC = MathContext.DECIMAL64;

    public static String arithmetic(Figure f, BigDecimal computed, JsonNode recipe) {
        if (f == null || f.value == null || computed == null) return null;
        BigDecimal stated = f.value, got = computed;
        if (recipe != null && Checker.isChange(recipe) && f.signHint == 0) { stated = stated.abs(); got = got.abs(); }
        if (got.signum() == 0) return null;

        // the same size, the other sign: "rose" where the sheets show a fall
        if (stated.signum() != 0 && stated.signum() != got.signum() && near(stated.abs(), got.abs(), f))
            return got.signum() < 0 ? "the size is right but the sheets show a fall, not a rise" : "the size is right but the sheets show a rise, not a fall";

        // off by a power of ten, or by a lakh or crore: thousands written as units, or a percent as a share
        if (stated.signum() != 0) {
            BigDecimal ratio = stated.abs().divide(got.abs(), MC);
            for (int[] k : new int[][]{{100, 0}, {1000, 1}, {100000, 2}, {1000000, 3}, {10000000, 4}}) {
                BigDecimal x = BigDecimal.valueOf(k[0]);
                if (close(ratio, x) || close(ratio, BigDecimal.ONE.divide(x, MC))) {
                    String bigger = ratio.compareTo(BigDecimal.ONE) > 0 ? "bigger" : "smaller";
                    String[] what = {"100 times " + bigger + ", so a share may have been written as a percent or the other way round",
                            "1,000 times " + bigger + ", so thousands and units may have been mixed up",
                            "a lakh times " + bigger + ", so the unit (lakh) may have been mixed up",
                            "a million times " + bigger + ", so the unit (million) may have been mixed up",
                            "a crore times " + bigger + ", so the unit (crore) may have been mixed up"};
                    return "the number is " + what[k[1]];
                }
            }
        }

        // just outside the rounding written: rounded the wrong way, or cut instead of rounded
        if (f.halfStep != null && f.halfStep.signum() > 0 && stated.subtract(got).abs().compareTo(f.halfStep.multiply(BigDecimal.valueOf(3))) <= 0)
            return "it's close, so it was likely rounded the wrong way or cut off instead of rounded";

        // digits: compare the two numbers written the same way (only for numbers with a few real digits, not 5,000 against 4,000)
        int dec = writtenDecimals(f);
        BigDecimal scale = scaleOf(f);
        String a = stated.abs().divide(scale, MC).setScale(dec, RoundingMode.HALF_UP).toPlainString();
        String b = got.abs().divide(scale, MC).setScale(dec, RoundingMode.HALF_UP).toPlainString();
        int real = a.replaceAll("[^0-9]", "").replaceAll("^0+", "").replaceAll("0+$", "").length();
        if (a.length() == b.length() && !a.equals(b) && real >= 2) {
            int diff = 0, first = -1;
            for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) { diff++; if (first < 0) first = i; }
            // a swap is telling even in a 2-digit number (61% against 16%); one changed digit needs at least 3 real digits
            if (diff == 2 && first + 1 < a.length() && a.charAt(first) == b.charAt(first + 1) && a.charAt(first + 1) == b.charAt(first))
                return "two digits look swapped (" + a + " against " + b + "), likely a typing slip";
            if (diff == 1 && real >= 3) return "one digit is different (" + a + " against " + b + "), likely a typing slip";
        }


        BigDecimal pct = stated.subtract(got).divide(got.abs(), MC).multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP);
        return "it is " + pct.abs().toPlainString() + "% " + (pct.signum() > 0 ? "higher" : "lower") + " than the sheets, and no simple slip explains it";
    }

    private static boolean near(BigDecimal a, BigDecimal b, Figure f) {
        BigDecimal tol = (f.halfStep == null ? BigDecimal.ZERO : f.halfStep).add(b.multiply(new BigDecimal("0.000000001")));
        return a.subtract(b).abs().compareTo(tol) <= 0;
    }

    private static boolean close(BigDecimal ratio, BigDecimal target) {
        return ratio.subtract(target).abs().compareTo(target.multiply(new BigDecimal("0.01"))) <= 0;
    }

    static int writtenDecimals(Figure f) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d[\\d,]*(?:\\.(\\d+))?").matcher(f.text == null ? "" : f.text);
        return m.find() && m.group(1) != null ? m.group(1).length() : 0;
    }

    static BigDecimal scaleOf(Figure f) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?").matcher(f.text == null ? "" : f.text);
        if (!m.find()) return BigDecimal.ONE;
        BigDecimal w = new BigDecimal(m.group().replace(",", ""));
        if (w.signum() == 0) return BigDecimal.ONE;
        BigDecimal s = f.value.abs().divide(w, MC);
        return s.signum() == 0 ? BigDecimal.ONE : s;
    }
}
