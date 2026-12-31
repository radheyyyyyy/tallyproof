package com.tallyproof.web.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.tallyproof.web.model.CheckJob;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * The marked-up report as a PDF: every figure with its mark, the sentence with the figure picked out
 * (green when it matches, struck through in red when wrong), what the sheets give, the suggested fix,
 * the likely cause and how it was checked. Fonts: DejaVu Sans (free licence), bundled, so ₹ and € print.
 */
public class PdfReport {
    private static final Color INK = new Color(0x0b1f3a), SLATE = new Color(0x4a5b72), QUIET = new Color(0x7b8a9e), RULE = new Color(0xd9e1e9),
            TICK = new Color(0x0e9f6e), TICK_WASH = new Color(0xe4f5ee), PENCIL = new Color(0xd92d3a), PENCIL_WASH = new Color(0xfbe9ea),
            UNSURE_WASH = new Color(0xeef1f5);
    private static final float M = 50, W = PDRectangle.A4.getWidth(), H = PDRectangle.A4.getHeight();

    private final PDDocument doc = new PDDocument();
    private final PDFont reg, bold;
    private PDPageContentStream cs;
    private float y;
    private int pageNo = 0;
    private final String footer;
    private final Map<Integer, Boolean> glyphOk = new HashMap<>();

    private PdfReport(String footer) throws IOException {
        this.footer = footer;
        reg = load("/pdf-fonts/DejaVuSans.ttf");
        bold = load("/pdf-fonts/DejaVuSans-Bold.ttf");
    }

    private PDFont load(String path) throws IOException {
        try (InputStream in = PdfReport.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("font missing: " + path);
            return PDType0Font.load(doc, in);
        }
    }

    public static byte[] make(CheckJob j, JsonNode figures) throws IOException {
        String when = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'").format(j.createdAt.atOffset(ZoneOffset.UTC));
        PdfReport p = new PdfReport("Tallyproof check of " + j.reportName + ", " + when);
        try {
            p.build(j, figures, when);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            p.cs.close();
            p.doc.save(out);
            return out.toByteArray();
        } finally { p.doc.close(); }
    }

    private void build(CheckJob j, JsonNode figures, String when) throws IOException {
        newPage();
        text(bold, 9, TICK, M, y, "TALLYPROOF CHECK"); y -= 26;
        for (String line : wrap(clean(j.reportName), bold, 20, W - 2 * M)) { text(bold, 20, INK, M, y, line); y -= 25; }
        text(reg, 10, SLATE, M, y, "Checked " + when + (j.writer == null ? "" : ". Cells found by " + clean(j.writer))); y -= 28;
        // the three counts
        float bw = (W - 2 * M - 20) / 3;
        Object[][] boxes = {{j.matched, "match the sheets", TICK, TICK_WASH}, {j.wrong, "wrong", PENCIL, PENCIL_WASH}, {j.notChecked, "couldn't be checked", SLATE, UNSURE_WASH}};
        for (int i = 0; i < 3; i++) {
            float x = M + i * (bw + 10);
            box(x, y - 46, bw, 52, (Color) boxes[i][3]);
            text(bold, 22, (Color) boxes[i][2], x + 12, y - 20, String.valueOf(boxes[i][0]));
            text(reg, 10, SLATE, x + 12, y - 36, (String) boxes[i][1]);
        }
        y -= 70;
        int reviewed = 0; for (JsonNode f : figures) if (f.path("reviewed").asBoolean(false)) reviewed++;
        text(reg, 9.5f, QUIET, M, y, "Reviewed by the owner: " + reviewed + " of " + figures.size() + " figures. Wrong figures come first."); y -= 22;

        List<JsonNode> order = new ArrayList<>();
        figures.forEach(order::add);
        Map<String, Integer> rank = Map.of("WRONG", 0, "NOT_CHECKED", 1, "MATCHED", 2);
        // wrong figures first, the biggest mistake at the top, then the rest in report order
        order.sort(Comparator.comparingInt((JsonNode f) -> rank.getOrDefault(f.path("verdict").asText(), 3))
                .thenComparing((JsonNode f) -> -f.path("offBy").asDouble(-1)).thenComparingInt(f -> f.path("n").asInt()));
        for (JsonNode f : order) figure(f);
        if (order.isEmpty()) text(reg, 11, SLATE, M, y, "No figures were found in this report.");
    }

    private void figure(JsonNode f) throws IOException {
        String v = f.path("verdict").asText();
        Color c = v.equals("MATCHED") ? TICK : v.equals("WRONG") ? PENCIL : SLATE;
        Color wash = v.equals("MATCHED") ? TICK_WASH : v.equals("WRONG") ? PENCIL_WASH : UNSURE_WASH;
        String label = f.path("setAside").asBoolean(false) ? "Set aside (not a figure)" : v.equals("MATCHED") ? "Matches" : v.equals("WRONG") ? "Wrong" : "Can't tell yet";
        String sentence = clean(f.path("sentenceText").asText());
        List<String> lines = new ArrayList<>();
        float tw = W - 2 * M - 14;
        if (v.equals("WRONG") && f.hasNonNull("sourceValue")) lines.add("The sheets give " + clean(nice(f.get("sourceValue").asText())) + ".");
        if (f.hasNonNull("suggestion")) lines.add("Suggested fix: " + clean(f.path("suggestedSentence").asText(f.get("suggestion").asText())));
        if (f.hasNonNull("cause")) lines.add("Likely cause: " + clean(f.get("cause").asText()) + ".");
        if (v.equals("NOT_CHECKED") && f.hasNonNull("note")) lines.add("Why not: " + clean(f.get("note").asText()) + ".");
        if (f.hasNonNull("recipeWords")) lines.add("Checked as: " + clean(f.get("recipeWords").asText()));
        if (f.path("reviewed").asBoolean(false)) lines.add("Reviewed" + (f.hasNonNull("reviewNote") ? ": " + clean(f.get("reviewNote").asText()) : "."));
        // height needed, so a figure isn't split over two pages
        float need = 30 + 15 * marked(sentence, f, tw, false);
        for (String l : lines) need += 13 * wrap(l, reg, 9.5f, tw).size();
        if (y - need < M + 30) newPage();
        box(M, y - 15, 3, -need + 18, c);
        float lw = bold.getStringWidth(label) / 1000 * 9 + 12;
        box(M + 14, y - 13, lw, 15, wash);
        text(bold, 9, c, M + 20, y - 9, label);
        text(bold, 11, INK, M + 22 + lw, y - 9, clean(f.path("figure").asText()));
        y -= 30;
        marked(sentence, f, tw, true);
        for (String l : lines) for (String w : wrap(l, reg, 9.5f, tw)) { text(reg, 9.5f, SLATE, M + 14, y, w); y -= 13; }
        y -= 10;
        line(M, y + 4, W - M, y + 4, RULE);
        y -= 10;
    }

    /** the sentence with the figure picked out; returns the number of lines (and draws them when draw is true) */
    private int marked(String s, JsonNode f, float width, boolean draw) throws IOException {
        int a = f.path("start").asInt(-1), b = f.path("end").asInt(-1);
        String fig = clean(f.path("figure").asText());
        if (!(a >= 0 && b > a && b <= s.length() && s.substring(a, b).trim().equals(fig))) { a = s.indexOf(fig); b = a + fig.length(); }
        record Piece(String t, boolean hit) { }
        List<Piece> pieces = new ArrayList<>();
        if (a < 0 || fig.isEmpty()) for (String w : s.split(" ")) pieces.add(new Piece(w, false));
        else {
            for (String w : s.substring(0, a).split(" ")) if (!w.isEmpty()) pieces.add(new Piece(w, false));
            pieces.add(new Piece(s.substring(a, b), true));
            String rest = s.substring(b);
            boolean glued = !rest.isEmpty() && rest.charAt(0) != ' ';
            String[] ws = rest.trim().split(" ");
            for (int i = 0; i < ws.length; i++) if (!ws[i].isEmpty()) pieces.add(new Piece((i == 0 && glued ? "\u0000" : "") + ws[i], false));
        }
        float size = 11, space = reg.getStringWidth(" ") / 1000 * size, x = M + 14;
        int lines = 1;
        String v = f.path("verdict").asText();
        for (Piece p : pieces) {
            boolean glue = p.t.startsWith("\u0000");
            String t = glue ? p.t.substring(1) : p.t;
            PDFont font = p.hit ? bold : reg;
            float w = font.getStringWidth(t) / 1000 * size;
            if (x > M + 14 && x + (glue ? 0 : space) + w > M + 14 + width) { lines++; x = M + 14; if (draw) y -= 15; glue = true; }
            if (x > M + 14 && !glue) x += space;
            if (draw) {
                if (p.hit) {
                    Color wash = v.equals("MATCHED") ? TICK_WASH : v.equals("WRONG") ? PENCIL_WASH : UNSURE_WASH;
                    box(x - 2, y - 3, w + 4, 14, wash);
                    text(bold, size, v.equals("MATCHED") ? TICK : v.equals("WRONG") ? PENCIL : INK, x, y, t);
                    if (v.equals("WRONG")) line(x, y + 3.5f, x + w, y + 3.5f, PENCIL);
                } else text(reg, size, INK, x, y, t);
            }
            x += w;
        }
        if (draw) y -= 17;
        return lines;
    }

    private void newPage() throws IOException {
        if (cs != null) cs.close();
        PDPage pg = new PDPage(PDRectangle.A4);
        doc.addPage(pg);
        cs = new PDPageContentStream(doc, pg);
        pageNo++;
        text(reg, 8, QUIET, M, 28, clean(footer));
        text(reg, 8, QUIET, W - M - 40, 28, "Page " + pageNo);
        y = H - M;
    }

    private void text(PDFont font, float size, Color c, float x, float yy, String t) throws IOException {
        cs.beginText(); cs.setFont(font, size); cs.setNonStrokingColor(c); cs.newLineAtOffset(x, yy); cs.showText(t); cs.endText();
    }
    private void box(float x, float yy, float w, float h, Color c) throws IOException { cs.setNonStrokingColor(c); cs.addRect(x, yy, w, h); cs.fill(); }
    private void line(float x1, float y1, float x2, float y2, Color c) throws IOException {
        cs.setStrokingColor(c); cs.setLineWidth(1.2f); cs.moveTo(x1, y1); cs.lineTo(x2, y2); cs.stroke();
    }

    private List<String> wrap(String t, PDFont font, float size, float width) throws IOException {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : t.split(" ")) {
            String next = cur.length() == 0 ? w : cur + " " + w;
            if (font.getStringWidth(next) / 1000 * size > width && cur.length() > 0) { out.add(cur.toString()); cur = new StringBuilder(w); }
            else cur = new StringBuilder(next);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out.isEmpty() ? List.of("") : out;
    }

    /** 22.9193 -> 22.92, 4263139 -> 4,263,139; anything that isn't a plain number stays as it is */
    static String nice(String v) {
        try {
            java.math.BigDecimal b = new java.math.BigDecimal(v);
            int dp = b.abs().compareTo(java.math.BigDecimal.ONE) < 0 ? 4 : 2;
            java.text.DecimalFormat f = new java.text.DecimalFormat("#,##0." + "#".repeat(dp), java.text.DecimalFormatSymbols.getInstance(Locale.US));
            return f.format(b);
        } catch (Exception e) { return v; }
    }

    /** text a PDF font can print: no control characters, and any sign the font lacks becomes "?" */
    private String clean(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        s.replaceAll("[\\r\\n\\t]+", " ").codePoints().forEach(cp -> {
            if (Character.isISOControl(cp)) return;
            boolean ok = glyphOk.computeIfAbsent(cp, k -> { try { reg.encode(new String(Character.toChars(k))); bold.encode(new String(Character.toChars(k))); return true; } catch (Exception e) { return false; } });
            b.append(ok ? new String(Character.toChars(cp)) : "?");
        });
        return b.toString();
    }
}
