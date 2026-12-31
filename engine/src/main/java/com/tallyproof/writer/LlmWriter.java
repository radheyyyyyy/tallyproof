package com.tallyproof.writer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeRunner;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * Asks any OpenAI-compatible chat endpoint for figures and recipes.
 *   TP_LLM_URL   default http://localhost:11434/v1  (Ollama on your own laptop, free and private)
 *   TP_LLM_MODEL default qwen2.5:7b                  (any model you have pulled)
 *   TP_LLM_KEY   optional, for hosted services
 * Only the sheet map and the report's sentences are sent, never the whole spreadsheet.
 */
public class LlmWriter implements RecipeWriter {
    private final String url, model, key;
    static final int MAX_ANSWER_TOKENS = 12_000;

    public LlmWriter() { this(null, null, null); }

    /** null or blank values fall back to the TP_LLM_* environment variables, then to the defaults */
    public LlmWriter(String url, String model, String key) {
        this.url = blank(url) ? env("TP_LLM_URL", "http://localhost:11434/v1") : url;
        this.model = blank(model) ? env("TP_LLM_MODEL", "qwen2.5:7b") : model;
        this.key = blank(key) ? env("TP_LLM_KEY", "") : key;
    }
    private static boolean blank(String s) { return s == null || s.isBlank(); }

    /** shown to users and written into proof records, so it never includes the endpoint address (it can hold an account id) */
    public String name() { return "AI (" + model + ")"; }

    private static String env(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }

    @Override
    public List<Planned> write(Report report, SheetStore sheets) throws Exception {
        ObjectNode body = RecipeRunner.JSON.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0);
        // some hosts stop answers after a few hundred words unless told otherwise, which cuts the list short
        body.put("max_tokens", MAX_ANSWER_TOKENS);
        ArrayNode msgs = body.putArray("messages");
        msgs.addObject().put("role", "system").put("content", Prompt.RULES);
        msgs.addObject().put("role", "user").put("content", Prompt.inputs(report, sheets));
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url.replaceAll("/$", "") + "/chat/completions"))
                .timeout(Duration.ofMinutes(4))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (!key.isBlank()) rb.header("Authorization", "Bearer " + key);
        HttpResponse<String> res = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                .send(rb.build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new RuntimeException("AI endpoint answered " + res.statusCode());
        String content = RecipeRunner.JSON.readTree(res.body()).path("choices").path(0).path("message").path("content").asText();
        return FileWriter.parse(RecipeRunner.JSON.readTree(extractJson(content)));
    }

    /** models often wrap JSON in ``` fences or add a sentence; take the outermost [ ... ] */
    public static String extractJson(String s) {
        int a = s.indexOf('['), b = s.lastIndexOf(']');
        if (a < 0) throw new RuntimeException("AI gave no JSON list");
        if (b > a) {
            String whole = s.substring(a, b + 1);
            try { RecipeRunner.JSON.readTree(whole); return whole; } catch (Exception ignored) { }
        }
        // the answer was cut off part-way: keep every figure that arrived whole
        String part = s.substring(a);
        for (int cut = part.lastIndexOf('}'); cut > 0; cut = part.lastIndexOf('}', cut - 1)) {
            String tryIt = part.substring(0, cut + 1) + "]";
            try { if (RecipeRunner.JSON.readTree(tryIt).isArray()) return tryIt; } catch (Exception ignored) { }
        }
        throw new RuntimeException("AI gave no usable JSON list");
    }
}
