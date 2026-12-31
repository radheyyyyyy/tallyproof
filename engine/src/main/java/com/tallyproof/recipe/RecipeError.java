package com.tallyproof.recipe;

/** A recipe that cannot be run: unknown table or column, no rows, bad shape. Leads to "Couldn't check". */
public class RecipeError extends Exception {
    public RecipeError(String m) { super(m); }
}
