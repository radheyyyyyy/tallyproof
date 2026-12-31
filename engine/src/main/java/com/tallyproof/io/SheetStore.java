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
        public int totalRows;      // rows labelled "Total" that sums leave out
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
            List<List<String>> rows = fromHeader(readCsv(file));
            if (rows.size() < 2) throw new IllegalArgumentException("The CSV file " + file.getFileName() + " needs a header row and at least one row of data.");
            addTable(safe(fn.substring(0, fn.length() - 4)), file.getFileName().toString(), rows);
        } else if (fn.endsWith(".xlsx") || fn.endsWith(".xls")) {
            try (Workbook wb = WorkbookFactory.create(file.toFile(), null, true)) {
                DataFormatter fmt = new DataFormatter(Locale.ROOT);
                for (Sheet sh : wb) {
                    // a merged block (e.g. "North" spanning six rows) counts for every row it covers
                    Map<Long, String> merged = new HashMap<>();
                    for (org.apache.poi.ss.util.CellRangeAddress ra : sh.getMergedRegions()) {
                        Row top = sh.getRow(ra.getFirstRow());
                        String v = top == null ? "" : cellText(top.getCell(ra.getFirstColumn()), fmt);
                        if (v.isBlank()) continue;
                        // merged blocks across a title row are just titles; only fill down within a column
                        if (ra.getFirstColumn() != ra.getLastColumn()) continue;
                        for (int rr = ra.getFirstRow(); rr <= Math.min(ra.getLastRow(), ra.getFirstRow() + 100_000); rr++)
                            merged.put(((long) rr << 16) | ra.getFirstColumn(), v);
                    }
                    List<List<String>> rows = new ArrayList<>();
                    for (Row r : sh) {
                        List<String> cells = new ArrayList<>();
                        int last = Math.min(Math.max(r.getLastCellNum(), 0), MAX_COLUMNS);
                        for (int c = 0; c < last; c++) {
                            Cell cell = r.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                            String v = cellText(cell, fmt);
                            if (v.isBlank()) v = merged.getOrDefault(((long) r.getRowNum() << 16) | c, "");
                            cells.add(clip(v));
                        }
                        if (cells.stream().anyMatch(x -> !x.isBlank())) { count(cells.size()); rows.add(cells); }
                    }
                    rows = fromHeader(rows);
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
                if (DateUtil.isCellDateFormatted(cell)) {
                    java.time.LocalDateTime d = cell.getLocalDateTimeCellValue();
                    return d.toLocalTime().equals(java.time.LocalTime.MIDNIGHT) ? d.toLocalDate().toString() : d.toString().replace('T', ' ');
                }
                BigDecimal v = new BigDecimal(Double.toString(cell.getNumericCellValue()));
                // a cell shown as 7.5% holds 0.075; keep the number people see, the way a CSV export would
                String f = cell.getCellStyle().getDataFormatString();
                if (f != null && f.replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]", "").contains("%")) v = v.movePointRight(2);
                return v.stripTrailingZeros().toPlainString();
            case STRING: return cell.getRichStringCellValue().getString().trim();
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default: return "";
        }
    }

    /**
     * Drops title rows above the real header: "Sharma Traders - Sales FY 2025-26" in row 1, a blank row, then the
     * column names in row 3. The header is the first row that fills most of the columns the data rows use.
     */
    public static List<List<String>> fromHeader(List<List<String>> rows) {
        if (rows.size() < 3) return rows;
        int look = Math.min(rows.size(), 12);
        int widest = 0;
        for (int i = 0; i < Math.min(rows.size(), 40); i++) widest = Math.max(widest, filled(rows.get(i)));
        for (int i = 0; i < look - 1; i++) {
            List<String> r = rows.get(i);
            int n = filled(r);
            if (n < 2 && widest >= 2) continue;
            if (n * 10 < widest * 6) continue;
            long numbers = r.stream().filter(x -> !x.isBlank() && toNumber(x) != null).count();
            if (numbers * 2 > n) continue;          // a header is mostly words
            return i == 0 ? rows : new ArrayList<>(rows.subList(i, rows.size()));
        }
        return rows;
    }

    private static int filled(List<String> r) { int n = 0; for (String x : r) if (!x.isBlank()) n++; return n; }

    private static String clip(String s) { return s.length() > MAX_CELL_CHARS ? s.substring(0, MAX_CELL_CHARS) : s; }

    /** what people type for "nothing here": treated as an empty cell, not as text */
    public static boolean isPlaceholder(String x) {
        String v = x.trim().toLowerCase(Locale.ROOT);
        return v.equals("-") || v.equals("–") || v.equals("—") || v.equals("n/a") || v.equals("na") || v.equals("nil") || v.equals("#n/a") || v.equals("..") || v.equals("x");
    }

    private static final java.util.regex.Pattern TOTAL = java.util.regex.Pattern.compile("(?i)^((grand|sub)[\\s-]*)?totals?:?$");
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};

    /** a date written in a cell: 2025-06-01, 01/06/2025 (day first), Jun-25, June 2025 */
    public static java.time.LocalDate date(String x, boolean dayFirst) {
        String v = x.trim();
        try {
            if (v.matches("\\d{4}-\\d{2}-\\d{2}( .*)?")) return java.time.LocalDate.parse(v.substring(0, 10));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})").matcher(v);
            if (m.matches()) {
                int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2)), y = Integer.parseInt(m.group(3));
                if (y < 100) y += 2000;
                return dayFirst ? java.time.LocalDate.of(y, b, a) : java.time.LocalDate.of(y, a, b);
            }
            m = java.util.regex.Pattern.compile("(?i)([a-z]{3,9})[ '\\-]+(\\d{2}|\\d{4})").matcher(v);
            if (m.matches()) {
                int mon = monthOf(m.group(1)); if (mon == 0) return null;
                int y = Integer.parseInt(m.group(2)); if (y < 100) y += 2000;
                return java.time.LocalDate.of(y, mon, 1);
            }
        } catch (Exception e) { return null; }
        return null;
    }

    private static int monthOf(String w) {
        String x = w.toLowerCase(Locale.ROOT);
        for (int i = 0; i < 12; i++) {
            String full = MONTHS[i].toLowerCase(Locale.ROOT);
            if (x.equals(full) || (x.length() >= 3 && full.startsWith(x) && (x.length() == 3 || x.equals("sept")))) return i + 1;
        }
        return 0;
    }

    private void addTable(String name, String source, List<List<String>> rows) throws SQLException {
        if (tables.size() >= MAX_TABLES) throw new TooBig("There are too many sheets: up to " + MAX_TABLES + " in all.");
        List<String> head = rows.get(0);
        List<List<String>> body = new ArrayList<>();
        for (List<String> r : rows.subList(1, rows.size())) {
            List<String> c = new ArrayList<>(r);
            c.replaceAll(x -> isPlaceholder(x) ? "" : x);
            body.add(c);
        }
        Table t = new Table();
        t.name = uniqueName(name);
        t.source = source;
        t.rows = body.size();
        int width = head.size();
        for (List<String> r : body) width = Math.max(width, r.size());
        width = Math.min(width, MAX_COLUMNS);
        Set<String> used = new HashSet<>();
        List<Integer> dateCols = new ArrayList<>();
        List<Boolean> dayFirst = new ArrayList<>();
        for (int c = 0; c < width; c++) {
            Column col = new Column();
            String h = c < head.size() ? head.get(c) : "";
            col.header = h.isBlank() ? "column_" + (c + 1) : h;
            String n = safe(col.header);
            while (!used.add(n)) n = n + "_2";
            col.name = n;
            final int ci = c;
            List<String> vals = body.stream().map(r -> ci < r.size() ? r.get(ci) : "").filter(x -> !x.isBlank()).toList();
            col.numeric = !vals.isEmpty() && vals.stream().allMatch(x -> toNumber(x) != null);
            t.columns.add(col);
            if (!col.numeric && !vals.isEmpty()) {
                // day first unless a value can only be month first (13 and up in the second place)
                boolean df = vals.stream().noneMatch(x -> x.matches("\\d{1,2}[/.-](1[3-9]|2\\d|3[01])[/.-]\\d{2,4}"));
                boolean ambiguous = vals.stream().anyMatch(x -> x.matches("\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}"))
                        && vals.stream().noneMatch(x -> x.matches("(1[3-9]|2\\d|3[01])[/.-]\\d{1,2}[/.-]\\d{2,4}")) && df;
                if (!ambiguous && vals.stream().allMatch(x -> date(x, df) != null)) { dateCols.add(c); dayFirst.add(df); }
            }
        }
        // a date column also gets month, quarter and year columns, so "units sold in June 2025" can be checked
        int baseCols = t.columns.size();
        for (int k = 0; k < dateCols.size(); k++) {
            Column dc = t.columns.get(dateCols.get(k));
            for (String part : List.of("month", "quarter", "year")) {
                Column col = new Column();
                col.name = dc.name + "_" + part; col.header = dc.header + " (" + part + ")";
                col.numeric = part.equals("year");
                while (!used.add(col.name)) col.name = col.name + "_2";
                t.columns.add(col);
            }
        }
        // rows labelled "Total" or "Grand total" repeat the rows above; sums leave them out (see RecipeRunner)
        boolean[] total = new boolean[body.size()];
        int totals = 0;
        for (int i = 0; i < body.size(); i++) {
            for (int c = 0; c < Math.min(baseCols, body.get(i).size()); c++)
                if (!t.columns.get(c).numeric && TOTAL.matcher(body.get(i).get(c).trim()).matches()) { total[i] = true; totals++; break; }
        }
        t.totalRows = totals;
        StringBuilder ddl = new StringBuilder("CREATE TABLE \"" + t.name + "\" (");
        for (int i = 0; i < t.columns.size(); i++) {
            Column col = t.columns.get(i);
            ddl.append(i == 0 ? "" : ", ").append('"').append(col.name).append("\" ").append(col.numeric ? "DECIMAL(38,10)" : "VARCHAR");
        }
        ddl.append(", \"" + TOTAL_COL + "\" BOOLEAN)");
        try (Statement st = db.createStatement()) { st.execute(ddl.toString()); }
        String qs = String.join(",", Collections.nCopies(t.columns.size() + 1, "?"));
        try (PreparedStatement ps = db.prepareStatement("INSERT INTO \"" + t.name + "\" VALUES (" + qs + ")")) {
            for (int ri = 0; ri < body.size(); ri++) {
                List<String> r = body.get(ri);
                for (int i = 0; i < baseCols; i++) {
                    String v = i < r.size() ? r.get(i) : "";
                    if (t.columns.get(i).numeric) {
                        BigDecimal b = toNumber(v);
                        if (b == null) ps.setNull(i + 1, Types.DECIMAL); else ps.setBigDecimal(i + 1, b);
                    } else ps.setString(i + 1, v.isBlank() ? null : v);
                }
                int at = baseCols;
                for (int k = 0; k < dateCols.size(); k++) {
                    int c = dateCols.get(k);
                    String v = c < r.size() ? r.get(c) : "";
                    java.time.LocalDate d = v.isBlank() ? null : date(v, dayFirst.get(k));
                    if (d == null) { ps.setNull(++at, Types.VARCHAR); ps.setNull(++at, Types.VARCHAR); ps.setNull(++at, Types.DECIMAL); continue; }
                    ps.setString(++at, MONTHS[d.getMonthValue() - 1]);
                    ps.setString(++at, "Q" + ((d.getMonthValue() - 1) / 3 + 1));
                    ps.setBigDecimal(++at, BigDecimal.valueOf(d.getYear()));
                }
                ps.setBoolean(t.columns.size() + 1, total[ri]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        for (Column col : t.columns) {
            try (Statement st = db.createStatement()) {
                if (col.numeric) {
                    ResultSet rs = st.executeQuery("SELECT min(\"" + col.name + "\"), max(\"" + col.name + "\") FROM \"" + t.name + "\" WHERE NOT \"" + TOTAL_COL + "\"");
                    rs.next(); col.min = rs.getBigDecimal(1); col.max = rs.getBigDecimal(2);
                    if (col.min == null) { col.min = BigDecimal.ZERO; col.max = BigDecimal.ZERO; }
                } else {
                    ResultSet rs = st.executeQuery("SELECT DISTINCT \"" + col.name + "\" FROM \"" + t.name + "\" WHERE \"" + col.name + "\" IS NOT NULL ORDER BY 1 LIMIT 41");
                    while (rs.next()) col.sampleValues.add(rs.getString(1));
                }
            }
        }
        tables.put(t.name, t);
    }

    /** hidden column marking rows labelled Total; not shown in the sheet map */
    public static final String TOTAL_COL = "tp_total_row";

    private String uniqueName(String n) {
        String x = n; int i = 2;
        while (tables.containsKey(x)) x = n + "_" + (i++);
        return x;
    }

    public static BigDecimal toNumber(String s) {
        if (s == null) return null;
        String x = s.trim().replace('\u2212', '-').replace('\u2013', '-').replace("\u00a0", "").replace(",", "");
        x = x.replaceAll("(?i)^(rs\\.?|inr|usd|eur|gbp|[$€£₹])\\s*", "").replaceAll("(?i)\\s*(inr|usd|eur|gbp|[$€£₹])$", "");
        x = x.replaceAll("^-\\s*(?i:(rs\\.?|inr|usd|eur|gbp|[$€£₹]))\\s*", "-");
        if (x.startsWith("+")) x = x.substring(1);
        boolean pct = x.endsWith("%");
        if (pct) x = x.substring(0, x.length() - 1).trim();
        if (x.startsWith("(") && x.endsWith(")")) x = "-" + x.substring(1, x.length() - 1).trim();
        if (!x.matches("-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?") && !x.matches("-?\\.\\d+")) return null;
        return new BigDecimal(x.startsWith("-.") ? "-0" + x.substring(1) : x.startsWith(".") ? "0" + x : x);
    }

    public static String safe(String s) {
        String x = s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (x.isEmpty()) x = "t";
        if (Character.isDigit(x.charAt(0))) x = "t_" + x;
        return x;
    }

    List<List<String>> readCsv(Path f) throws IOException {
        byte[] bytes = Files.readAllBytes(f);
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            text = new String(bytes, java.nio.charset.Charset.forName("windows-1252"));   // Excel on Windows saves CSV this way
        }
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        // which separator: the one that splits the first line into the most columns (outside quotes)
        String first = text.lines().findFirst().orElse("");
        char sep = ',';
        int best = -1;
        for (char c : new char[]{',', ';', '\t', '|'}) {
            int n = 0; boolean q = false;
            for (char ch : first.toCharArray()) { if (ch == '"') q = !q; else if (ch == c && !q) n++; }
            if (n > best) { best = n; sep = c; }
        }
        List<List<String>> out = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false;
        for (int i = 0; i <= text.length(); i++) {
            char ch = i < text.length() ? text.charAt(i) : '\n';
            if (q) {
                if (ch == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') { cur.append('"'); i++; }
                else if (ch == '"') q = false;
                else if (i == text.length()) { q = false; i--; }   // an unclosed quote ends at the end of the file
                else cur.append(ch);
            } else if (ch == '"' && cur.toString().isBlank()) { q = true; cur.setLength(0); }
            else if (ch == sep) { cells.add(clip(cur.toString().trim())); cur.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                cells.add(clip(cur.toString().trim())); cur.setLength(0);
                if (cells.stream().anyMatch(x -> !x.isBlank())) {
                    if (cells.size() > MAX_COLUMNS) cells = new ArrayList<>(cells.subList(0, MAX_COLUMNS));
                    count(cells.size());
                    out.add(cells);
                }
                cells = new ArrayList<>();
            } else cur.append(ch);
        }
        return out;
    }

    /** A short description of every table, the "sheet map" the AI sees instead of the whole file. */
    public String sheetMap() {
        StringBuilder b = new StringBuilder();
        for (Table t : tables.values()) {
            b.append("TABLE ").append(t.name).append("  (from ").append(t.source).append(", ").append(t.rows).append(" rows")
             .append(t.totalRows > 0 ? "; " + t.totalRows + " row(s) labelled Total are left out of sums" : "").append(")\n");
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
