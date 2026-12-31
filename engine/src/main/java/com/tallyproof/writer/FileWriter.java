package com.tallyproof.writer;

import com.fasterxml.jackson.databind.JsonNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeRunner;

import java.nio.file.*;
import java.util.*;

/** Reads figures and recipes that an AI (or a person) wrote earlier, in the format Prompt asks for. */
public class FileWriter implements RecipeWriter {
    private final Path file;
    public FileWriter(Path file) { this.file = file; }
    public String name() { return "recipes from file " + file.getFileName(); }

    @Override
    public List<Planned> write(Report report, SheetStore sheets) throws Exception {
        return parse(RecipeRunner.JSON.readTree(Files.readString(file)));
    }

    public static List<Planned> parse(JsonNode arr) {
        List<Planned> out = new ArrayList<>();
        if (arr.isObject() && arr.has("figures")) arr = arr.get("figures");
        for (JsonNode n : arr) {
            JsonNode rec = n.get("recipe");
            out.add(new Planned(n.path("sentence").asInt(-1), n.path("text").asText(null), n.path("label").asText(null),
                    rec == null || rec.isNull() ? null : rec, n.path("note").asText(null)));
        }
        return out;
    }
}
