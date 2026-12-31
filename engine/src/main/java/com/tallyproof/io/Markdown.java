package com.tallyproof.io;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Turns a Markdown report into plain paragraphs, so figures are shown and checked as people read them:
 * headings and list items become their own lines without the # or - marks, bold and links lose their marks, and each
 * table row becomes one line that names its columns ("Channel: Search; Spend: $26.4k").
 */
public final class Markdown {
    private Markdown() {}

    private static final Pattern RULE_ROW = Pattern.compile("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$");
    private static final Pattern LIST = Pattern.compile("^\\s{0,6}(?:[-*+•]|\\d{1,3}[.)])\\s+");
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}#{1,6}\\s+");
    private static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?");

    public static String toPlain(String md) {
        String[] lines = md.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder();
        List<String> header = null;
        StringBuilder para = new StringBuilder();
        Runnable flush = () -> { if (para.length() > 0) { out.append(para.toString().trim()).append("\n\n"); para.setLength(0); } };
        boolean fence = false;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.startsWith("```") || line.startsWith("~~~")) { fence = !fence; flush.run(); continue; }
            if (fence) continue;
            if (line.isEmpty()) { flush.run(); header = null; continue; }
            if (line.startsWith("|") || (line.contains("|") && header != null)) {
                flush.run();
                if (RULE_ROW.matcher(line).matches()) continue;
                List<String> cells = cells(line);
                if (header == null) { header = cells; if (!line.matches(".*\\d.*")) continue; }
                StringBuilder row = new StringBuilder();
                for (int i = 0; i < cells.size(); i++) {
                    if (cells.get(i).isEmpty()) continue;
                    if (row.length() > 0) row.append("; ");
                    String h = header != null && cells != header && i < header.size() ? header.get(i) : "";
                    row.append(h.isEmpty() ? cells.get(i) : h + ": " + cells.get(i));
                }
                if (row.length() > 0) out.append(inline(row.toString())).append("\n\n");
                continue;
            }
            header = null;
            if (line.matches("^(\\*\\s*){3,}$|^(-\\s*){3,}$|^(_\\s*){3,}$")) { flush.run(); continue; }
            boolean own = HEADING.matcher(line).find() || LIST.matcher(line).find();
            if (own) flush.run();
            String text = inline(QUOTE.matcher(LIST.matcher(HEADING.matcher(line).replaceFirst("")).replaceFirst("")).replaceFirst(""));
            if (para.length() > 0) para.append(' ');
            para.append(text);
            if (own) flush.run();
        }
        flush.run();
        return out.toString();
    }

    private static List<String> cells(String line) {
        String s = line.strip();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        List<String> out = new ArrayList<>();
        for (String c : s.split("(?<!\\\\)\\|", -1)) out.add(inline(c.strip()));
        return out;
    }

    static String inline(String s) {
        return s.replaceAll("!?\\[([^\\]]*)]\\([^)]*\\)", "$1")     // links and pictures keep their words
                .replaceAll("(\\*\\*|__)(.+?)\\1", "$2")              // bold
                .replaceAll("(?<![\\w*])[*_](\\S(?:.*?\\S)?)[*_](?![\\w*])", "$1") // italics
                .replaceAll("`([^`]*)`", "$1")
                .replace("\\|", "|").strip();
    }
}
