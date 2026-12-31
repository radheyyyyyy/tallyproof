package com.tallyproof.engine;

import com.fasterxml.jackson.databind.JsonNode;

/** What the writer (AI or rules) says about one figure: where it is and the recipe to check it. */
public class Planned {
    public int sentence;
    public String text;     // the figure exactly as written in the sentence
    public String label;    // what the figure is, in words
    public JsonNode recipe; // null if the writer could not build one
    public String note;     // why there is no recipe, if so

    public Planned() { }
    public Planned(int sentence, String text, String label, JsonNode recipe, String note) {
        this.sentence = sentence; this.text = text; this.label = label; this.recipe = recipe; this.note = note;
    }
}
