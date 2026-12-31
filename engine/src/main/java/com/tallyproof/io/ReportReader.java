package com.tallyproof.io;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Locale;

/** Reads a report's text from .txt, .md, .docx or .pdf. */
public class ReportReader {
    /** limits so one report can't use up the server's memory */
    public static final int MAX_CHARS = 300_000, MAX_PAGES = 300;

    /** thrown when a report is too big or not readable; its message is safe to show to the person */
    public static class Unreadable extends RuntimeException { public Unreadable(String m) { super(m); } }

    public static String read(Path f) throws Exception {
        String t = readAll(f);
        if (t.length() > MAX_CHARS) throw new Unreadable("The report is too long: up to " + MAX_CHARS + " characters (about 100 pages).");
        return t;
    }

    private static String readAll(Path f) throws Exception {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        if (n.endsWith(".txt") || n.endsWith(".md")) {
            try { String t = Files.readString(f, StandardCharsets.UTF_8); return n.endsWith(".md") ? Markdown.toPlain(t) : t; }
            catch (java.nio.charset.MalformedInputException e) { throw new Unreadable("The report isn't plain text (UTF-8)."); }
        }
        if (n.endsWith(".docx")) SheetStore.zipLimits();
        if (n.endsWith(".docx")) {
            try (InputStream in = Files.newInputStream(f); XWPFDocument d = new XWPFDocument(in)) {
                StringBuilder b = new StringBuilder();
                for (IBodyElement e : d.getBodyElements()) {
                    if (e instanceof XWPFParagraph p) b.append(p.getText()).append("\n\n");
                    else if (e instanceof XWPFTable t) {
                        for (XWPFTableRow r : t.getRows()) {
                            StringBuilder line = new StringBuilder();
                            for (XWPFTableCell c : r.getTableCells()) line.append(c.getText()).append(" ; ");
                            b.append(line).append("\n\n");
                        }
                    }
                }
                return b.toString();
            }
        }
        if (n.endsWith(".pdf")) {
            // keep at most 64 MB of the PDF's unpacked parts in memory, and read at most MAX_PAGES pages
            try (PDDocument d = Loader.loadPDF(f.toFile(), org.apache.pdfbox.io.MemoryUsageSetting.setupMainMemoryOnly(64L * 1024 * 1024).streamCache)) {
                if (d.isEncrypted()) throw new Unreadable("The PDF is locked with a password. Please upload an unlocked copy.");
                PDFTextStripper s = new PDFTextStripper();
                s.setEndPage(Math.min(d.getNumberOfPages(), MAX_PAGES));
                s.setParagraphStart("\n\n");
                return s.getText(d);
            }
        }
        throw new IllegalArgumentException("Report must be .txt, .md, .docx or .pdf: " + f);
    }
}
