package com.tallyproof.engine;

import com.tallyproof.io.SheetStore;
import java.util.List;

/**
 * Steps 3 and 4 of a check: find the figures and write a recipe for each.
 * This is the only place an AI is used, so it is pluggable:
 *  - RuleWriter: plain code, no AI (the offline fallback)
 *  - FileWriter: reads recipes an AI (or a person) wrote earlier into a JSON file
 *  - LlmWriter : asks any OpenAI-compatible endpoint (Ollama on your laptop, Groq, LM Studio, ...)
 */
public interface RecipeWriter {
    String name();
    List<Planned> write(Report report, SheetStore sheets) throws Exception;
}
