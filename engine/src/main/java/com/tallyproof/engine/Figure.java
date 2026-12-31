package com.tallyproof.engine;

import java.math.BigDecimal;

/**
 * One number written in the report, as the reader sees it.
 * value is the stated number in base units (e.g. "$1.2M" -> 1200000, "14%" -> 14).
 */
public class Figure {
    public enum Unit { NUMBER, MONEY, PERCENT, POINTS }

    public int sentence;        // index of the sentence in the report
    public String text;         // exactly as written, e.g. "$1.2M", "14%"
    public int start, end;      // character offsets inside the sentence
    public BigDecimal value;    // stated value in base units, sign included
    public Unit unit = Unit.NUMBER;
    public BigDecimal halfStep; // rounding allowance implied by how it was written
    public int signHint;        // +1 rose/grew, -1 fell/dropped, 0 none
    public enum Bound { EXACT, AT_LEAST, AT_MOST, ABOUT }
    public Bound bound = Bound.EXACT; // "more than 300" -> AT_LEAST, "under 5%" -> AT_MOST, "about 40" -> ABOUT

    @Override public String toString() { return "[" + sentence + "] " + text + " = " + value + " " + unit; }
}
