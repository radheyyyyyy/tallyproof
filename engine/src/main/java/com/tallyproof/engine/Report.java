package com.tallyproof.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The report's text cut into numbered sentences. Everything refers to figures by sentence number. */
public class Report {
    public final String name;
    public final List<String> sentences = new ArrayList<>();
    /** the paragraph each sentence belongs to, so a corrected copy keeps the paragraphs */
    public final List<Integer> paragraph = new ArrayList<>();

    private static final Pattern SPLIT = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z0-9\"(€$£₹])");

    /** short words that end with a full stop but don't end a sentence: "Rs. 5 lakh", "approx. 40%", "vs. Q1" */
    private static final Pattern ABBREV = Pattern.compile("(?i)(?:^|\\s|\\()(rs|vs|approx|appr|est|avg|incl|excl|no|nos|fig|figs|mr|mrs|ms|dr|st|inc|ltd|co|corp|dept|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec|e\\.g|i\\.e|cf|ca|c|[a-z])\\.$");

    public static List<String> split(String p) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = SPLIT.matcher(p);
        int from = 0;
        while (m.find()) {
            String head = p.substring(from, m.start());
            String tail = head.length() > 12 ? head.substring(head.length() - 12) : head;
            if (ABBREV.matcher(tail).find()) continue;   // keep "Rs. 5 lakh" together
            out.add(head); from = m.end();
        }
        out.add(p.substring(from));
        return out;
    }

    /** the report again, sentence by sentence, with some sentences swapped (index -> new text) */
    public String rebuild(java.util.Map<Integer, String> replaced) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < sentences.size(); i++) {
            if (i > 0) b.append(paragraph.get(i).equals(paragraph.get(i - 1)) ? " " : "\n\n");
            b.append(replaced.getOrDefault(i, sentences.get(i)));
        }
        return b.append('\n').toString();
    }

    public Report(String name, String fullText) {
        this.name = name;
        String clean = fullText.replace('\u00a0', ' ').replaceAll("[\\t ]+", " ");
        int pi = 0;
        for (String para : clean.split("\\r?\\n\\s*\\r?\\n|\\r?\\n(?=[#*-] )")) {
            String p = para.replaceAll("\\s*\\r?\\n\\s*", " ").trim();
            if (p.isEmpty()) continue;
            for (String s : split(p)) {
                s = s.trim();
                if (!s.isEmpty()) { sentences.add(s); paragraph.add(pi); }
            }
            pi++;
        }
    }
}
