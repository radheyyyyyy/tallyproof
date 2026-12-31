package com.tallyproof.web.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.tallyproof.web.model.CheckJob;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A check's figures as a spreadsheet, for working papers: Excel (.xlsx) or CSV.
 * Every cell is written as text. In the CSV, a cell that starts like a formula (= + - @) gets a
 * leading apostrophe, so a sentence from someone's report can never run as a formula when opened.
 */
public class Exports {
    static final String[] HEAD = {"#", "Verdict", "Figure in the report", "Sentence", "The sheets give", "Suggested fix",
            "Likely cause", "How it was checked", "Cells used", "Reviewed", "Review note", "Off by (%)"};

    static List<String[]> rows(JsonNode figures) {
        List<String[]> out = new ArrayList<>();
        for (JsonNode f : figures) {
            List<String> cells = new ArrayList<>();
            for (JsonNode c : f.path("cells")) cells.add(c.asText());
            out.add(new String[]{
                    String.valueOf(f.path("n").asInt() + 1),
                    f.path("setAside").asBoolean(false) ? "Set aside (not a figure)" : switch (f.path("verdict").asText()) { case "MATCHED" -> "Matches"; case "WRONG" -> "Wrong"; default -> "Can't tell yet"; },
                    f.path("figure").asText(), f.path("sentenceText").asText(), f.path("sourceValue").asText(""),
                    f.path("suggestion").asText(""), f.path("cause").asText(f.path("verdict").asText().equals("NOT_CHECKED") ? f.path("note").asText("") : ""),
                    f.path("recipeWords").asText(""), String.join("; ", cells),
                    f.path("reviewed").asBoolean(false) ? "Yes" : "", f.path("reviewNote").asText(""),
                    f.hasNonNull("offBy") ? f.get("offBy").asText() : ""});
        }
        return out;
    }

    /** a cell that a spreadsheet program could read as a formula is made plain text */
    static String safeCell(String v) {
        if (v == null) return "";
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
        return v;
    }

    public static byte[] csv(JsonNode figures) {
        StringBuilder b = new StringBuilder("\uFEFF");   // so Excel reads it as UTF-8 (₹, €)
        List<String[]> all = new ArrayList<>();
        all.add(HEAD); all.addAll(rows(figures));
        for (String[] r : all) {
            for (int i = 0; i < r.length; i++) {
                if (i > 0) b.append(',');
                b.append('"').append(safeCell(r[i]).replace("\"", "\"\"")).append('"');
            }
            b.append("\r\n");
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] xlsx(CheckJob j, JsonNode figures) throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont(); bold.setBold(true);
            CellStyle head = wb.createCellStyle(); head.setFont(bold);
            CellStyle wrap = wb.createCellStyle(); wrap.setWrapText(true); wrap.setVerticalAlignment(VerticalAlignment.TOP);
            Sheet s = wb.createSheet("Figures");
            Row h = s.createRow(0);
            for (int i = 0; i < HEAD.length; i++) { Cell c = h.createCell(i, CellType.STRING); c.setCellValue(HEAD[i]); c.setCellStyle(head); }
            int r = 1;
            for (String[] row : rows(figures)) {
                Row x = s.createRow(r++);
                for (int i = 0; i < row.length; i++) { Cell c = x.createCell(i, CellType.STRING); c.setCellValue(row[i]); c.setCellStyle(wrap); }
            }
            int[] widths = {5, 14, 18, 60, 16, 18, 50, 50, 50, 10, 30, 11};
            for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
            s.createFreezePane(0, 1);
            s.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(0, r - 1), 0, HEAD.length - 1));

            Sheet sum = wb.createSheet("Summary");
            String[][] lines = {{"Report", j.reportName}, {"Checked", j.createdAt.toString()}, {"Match", String.valueOf(j.matched)},
                    {"Wrong", String.valueOf(j.wrong)}, {"Can't tell yet", String.valueOf(j.notChecked)},
                    {"Report fingerprint (SHA-256)", j.reportSha256 == null ? "" : j.reportSha256}, {"Made by", "Tallyproof"}};
            for (int i = 0; i < lines.length; i++) {
                Row x = sum.createRow(i);
                Cell a = x.createCell(0, CellType.STRING); a.setCellValue(lines[i][0]); a.setCellStyle(head);
                x.createCell(1, CellType.STRING).setCellValue(lines[i][1]);
            }
            sum.setColumnWidth(0, 30 * 256); sum.setColumnWidth(1, 70 * 256);
            wb.write(out);
            return out.toByteArray();
        }
    }
}
