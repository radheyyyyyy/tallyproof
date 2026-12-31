package com.tallyproof.io;

import org.apache.poi.ss.usermodel.*;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/**
 * Loads source spreadsheets (Excel .xlsx or .csv) into an in-memory DuckDB database,
 * one table per sheet. Numbers are stored as exact decimals. The database is read-only
 * after loading and has no internet access (no extensions are loaded).
 */
public class SheetStore implements AutoCloseable {

    public static class Column {
        public String name;          // safe name used in recipes
        public String header;        // header as written in the file
        public boolean numeric;
        public List<String> sampleValues = new ArrayList<>(); // distinct values for text columns
        public BigDecimal min, max;
    }

    public static class Table {
        public String name;
        public String source;
        public int rows;
        public List<Column> columns = new ArrayList<>();
        public Column column(String n) {
            for (Column c : columns) if (c.name.equalsIgnoreCase(n)) return c;
            return null;
        }
    }

    /** limits so one upload can't use up the server's memory (a free server has 512 MB) */
    public static final int MAX_CELLS = 1_000_000, MAX_COLUMNS = 300, MAX_CELL_CHARS = 2_000, MAX_TABLES = 50;
    private long cellsLoaded = 0;

    static { zipLimits(); }

    /** refuse "zip bombs" (.xlsx and .docx are zip files); safe to call more than once */
    public static void zipLimits() {
        // refuse "zip bombs": .xlsx and .docx are zip files; a tiny file that unpacks to gigabytes is rejected
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(60L * 1024 * 1024);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxFileCount(2_000);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxTextSize(30L * 1024 * 1024);
    }

    public final Connection db;
    public final Map<String, Table> tables = new LinkedHashMap<>();

    /** thrown when a file is too big to check; its message is safe to show to the person */
    public static class TooBig extends RuntimeException { public TooBig(String m) { super(m); } }

    private void count(int cells) {
        cellsLoaded += cells;
        if (cellsLoaded > MAX_CELLS) throw new TooBig("The spreadsheets are too big: up to " + MAX_CELLS + " filled cells in all.");
    }

    public SheetStore() throws SQLException {
        Properties p = new Properties();
        p.setProperty("enable_external_access", "false");
        db = DriverManager.getConnection("jdbc:duckdb:", p);
    }

    public void load(Path file) throws Exception {
        String fn = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (fn.endsWith(".csv")) {
            List<List<String>> rows = readCsv(file);
            addTable(safe(fn.substring(0, fn.length() - 4)), file.getFileName().toString(), rows);
        } else if (fn.endsWith(".xlsx") || fn.endsWith(".xls")) {
            try (Workbook wb = WorkbookFactory.create(file.toFile(), null, true)) {
                DataFormatter fmt = new DataFormatter(Locale.ROOT);
                for (Sheet sh : wb) {
                    List<List<String>> rows = new ArrayList<>();
                    for (Row r : sh) {
                        List<String> cells = new ArrayList<>();
                        int last = Math.min(r.getLastCellNum(), MAX_COLUMNS);
                        for (int c = 0; c < last; c++) {
                            Cell cell = r.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                            cells.add(clip(cellText(cell, fmt)));
                        }
                        if (cells.stream().anyMatch(x -> !x.isBlank())) { count(cells.size()); rows.add(cells); }
                    }
                    if (rows.size() >= 2) addTable(safe(sh.getSheetName()), file.getFileName() + " / " + sh.getSheetName(), rows);
                }
            }
        } else throw new IllegalArgumentException("Not a spreadsheet: " + file);
    }

    /**
     * A cell's value. For a formula we read the result the spreadsheet app saved with the file (Excel, Google
     * Sheets and LibreOffice all save it) and never run the formula, so a file can't make the server do heavy work.
     */
    private static String cellText(Cell cell, DataFormatter fmt) {
        if (cell == null) return "";
        CellType t = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        switch (t) {
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) return fmt.formatRawCellContents(cell.getNumericCellValue(), cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString()).trim();
                return new BigDecimal(Double.toString(cell.getNumericCellValue())).stripTrailingZeros().toPlainString();
            case STRING: return cell.getRichStringCellValue().getString().trim();
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default: return "";
        }
    }

    private static String clip(String s) { return s.length() > MAX_CELL_CHARS ? s.substring(0, MAX_CELL_CHARS) : s; }

    private void addTable(String name, String source, List<List<String>> rows) throws SQLException {
        if (tables.size() >= MAX_TABLES) throw new TooBig("There are too many sheets: up to " + MAX_TABLES + " in all.");
        List<String> head = rows.get(0);
        List<List<String>> body = rows.subList(1, rows.size());
        Table t = new Table();
        t.name = uniqueName(name);
        t.source = source;
        t.rows = body.size();
        Set<String> used = new HashSet<>();
        for (int c = 0; c < head.size(); c++) {
            Column col = new Column();
            col.header = head.get(c).isBlank() ? "column_" + (c + 1) : head.get(c);
            String n = safe(col.header);
            while (!used.add(n)) n = n + "_2";
            col.name = n;
            final int ci = c;
            col.numeric = body.stream().map(r -> ci < r.size() ? r.get(ci) : "").filter(x -> !x.isBlank())
                    .allMatch(x -> toNumber(x) != null) && body.stream().anyMatch(r -> ci < r.size() && !r.get(ci).isBlank());
            t.columns.add(col);
        }
        StringBuilder ddl = new StringBuilder("CREATE TABLE \"" + t.name + "\" (");
        for (int i = 0; i < t.columns.size(); i++) {
            Column col = t.columns.get(i);
            ddl.append(i == 0 ? "" : ", ").append('"').append(col.name).append("\" ").append(col.numeric ? "DECIMAL(38,10)" : "VARCHAR");
        }
        ddl.append(")");
        try (Statement st = db.createStatement()) { st.execute(ddl.toString()); }
        String qs = String.join(",", Collections.nCopies(t.columns.size(), "?"));
        try (PreparedStatement ps = db.prepareStatement("INSERT INTO \"" + t.name + "\" VALUES (" + qs + ")")) {
            for (List<String> r : body) {
                for (int i = 0; i < t.columns.size(); i++) {
                    String v = i < r.size() ? r.get(i) : "";
                    if (t.columns.get(i).numeric) {
                        BigDecimal b = toNumber(v);
                        if (b == null) ps.setNull(i + 1, Types.DECIMAL); else ps.setBigDecimal(i + 1, b);
                    } else ps.setString(i + 1, v.isBlank() ? null : v);
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
        for (Column col : t.columns) {
            try (Statement st = db.createStatement()) {
                if (col.numeric) {
                    ResultSet rs = st.executeQuery("SELECT min(\"" + col.name + "\"), max(\"" + col.name + "\") FROM \"" + t.name + "\"");
                    rs.next(); col.min = rs.getBigDecimal(1); col.max = rs.getBigDecimal(2);
                } else {
                    ResultSet rs = st.executeQuery("SELECT DISTINCT \"" + col.name + "\" FROM \"" + t.name + "\" WHERE \"" + col.name + "\" IS NOT NULL ORDER BY 1 LIMIT 41");
                    while (rs.next()) col.sampleValues.add(rs.getString(1));
                }
            }
        }
        tables.put(t.name, t);
    }

    private String uniqueName(String n) {
        String x = n; int i = 2;
        while (tables.containsKey(x)) x = n + "_" + (i++);
        return x;
    }

    public static BigDecimal toNumber(String s) {
        if (s == null) return null;
        String x = s.trim().replace(",", "").replace("$", "").replace("€", "").replace("£", "").replace("₹", "");
        boolean pct = x.endsWith("%");
        if (pct) x = x.substring(0, x.length() - 1).trim();
        if (x.startsWith("(") && x.endsWith(")")) x = "-" + x.substring(1, x.length() - 1);
        if (!x.matches("-?\\d+(\\.\\d+)?([eE]-?\\d+)?")) return null;
        BigDecimal b = new BigDecimal(x);
        return b;
    }

    public static String safe(String s) {
        String x = s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (x.isEmpty()) x = "t";
        if (Character.isDigit(x.charAt(0))) x = "t_" + x;
        return x;
    }

    List<List<String>> readCsv(Path f) throws IOException {
        List<List<String>> out = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) { // throws on bytes that aren't UTF-8 text
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> cells = new ArrayList<>();
                StringBuilder cur = new StringBuilder();
                boolean q = false;
                for (int i = 0; i < line.length(); i++) {
                    char ch = line.charAt(i);
                    if (q) {
                        if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                        else if (ch == '"') q = false; else cur.append(ch);
                    } else if (ch == '"') q = true;
                    else if (ch == ',') { cells.add(cur.toString().trim()); cur.setLength(0); }
                    else cur.append(ch);
                }
                cells.add(cur.toString().trim());
                if (cells.size() > MAX_COLUMNS) cells = new ArrayList<>(cells.subList(0, MAX_COLUMNS));
                cells.replaceAll(SheetStore::clip);
                count(cells.size());
                out.add(cells);
            }
        }
        return out;
    }

    /** A short description of every table, the "sheet map" the AI sees instead of the whole file. */
    public String sheetMap() {
        StringBuilder b = new StringBuilder();
        for (Table t : tables.values()) {
            b.append("TABLE ").append(t.name).append("  (from ").append(t.source).append(", ").append(t.rows).append(" rows)\n");
            for (Column c : t.columns) {
                b.append("  - ").append(c.name);
                if (!c.name.equals(SheetStore.safe(c.header)) || !c.header.equals(c.name)) b.append("  [header: ").append(c.header).append("]");
                if (c.numeric) b.append("  number, ").append(c.min.stripTrailingZeros().toPlainString()).append(" to ").append(c.max.stripTrailingZeros().toPlainString());
                else {
                    b.append("  text");
                    if (c.sampleValues.size() <= 40) b.append(", values: ").append(String.join(" | ", c.sampleValues));
                    else b.append(", many values, e.g. ").append(String.join(" | ", c.sampleValues.subList(0, 5)));
                }
                b.append('\n');
            }
        }
        return b.toString();
    }

    @Override public void close() throws SQLException { db.close(); }
}
