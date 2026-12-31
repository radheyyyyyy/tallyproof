package com.tallyproof.engine;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** The verdict for one figure. */
public class Result {
    public enum Verdict { MATCHED, WRONG, NOT_CHECKED }
    public Figure figure;
    public String sentenceText;
    public String label;
    public JsonNode recipe;
    public Verdict verdict;
    public BigDecimal computed;   // what the source says, from the recipe
    public String note;           // reason for not checking, or what a nearby recipe matched
    public List<String> cells = new ArrayList<>();
    public String cause;          // for a wrong figure: the likely reason, in plain words
    public String suggestion;     // for a wrong figure: the number the sheets give, written like the figure
    /** for a wrong figure whose filter looks too narrow: what the sheets give without it, and that working-out */
    public BigDecimal wider;
    public JsonNode widerRecipe;
}
