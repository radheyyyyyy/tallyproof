package com.tallyproof.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The report's text cut into numbered sentences. Everything refers to figures by sentence number. */
public class Report {
    public final String name;
    public final List<String> sentences = new ArrayList<>();

    private static final Pattern SPLIT = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z0-9\"(€$£₹])");

    public Report(String name, String fullText) {
        this.name = name;
        String clean = fullText.replace('\u00a0', ' ').replaceAll("[\\t ]+", " ");
        for (String para : clean.split("\\r?\\n\\s*\\r?\\n|\\r?\\n(?=[#*-] )")) {
            String p = para.replaceAll("\\s*\\r?\\n\\s*", " ").trim();
            if (p.isEmpty()) continue;
            for (String s : SPLIT.split(p)) {
                s = s.trim();
                if (!s.isEmpty()) sentences.add(s);
            }
        }
    }
}
