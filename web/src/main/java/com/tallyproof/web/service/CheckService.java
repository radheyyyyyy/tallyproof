package com.tallyproof.web.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.engine.*;
import com.tallyproof.io.ReportReader;
import com.tallyproof.io.SheetStore;
import com.tallyproof.recipe.RecipeRunner;
import com.tallyproof.recipe.RecipeWords;
import com.tallyproof.web.AppProps;
import com.tallyproof.web.model.*;
import com.tallyproof.writer.LlmWriter;
import com.tallyproof.writer.RuleWriter;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Takes uploads, runs checks in the background with the Phase 0 engine, and keeps only the results.
 * Uploaded files are kept encrypted in the database for 24 hours, so a figure's recipe can be fixed, then deleted.
 */
@Service
public class CheckService {
    private static final Logger log = LoggerFactory.getLogger(CheckService.class);
    public static final Set<String> REPORT_TYPES = Set.of("txt", "md", "docx", "pdf"), SHEET_TYPES = Set.of("xlsx", "csv");
    public static final int MAX_SHEETS = 5;

    public static class QuotaException extends RuntimeException { public QuotaException(String m) { super(m); } }
    public static class BusyException extends RuntimeException { public BusyException(String m) { super(m); } }

    public record Upload(String name, byte[] data) { }

    public static final Duration KEEP_FILES = Duration.ofHours(24);
    private final Repos.Checks checks;
    private final AppProps props;
    private final Vault vault;
    private final Repos.Files files;
    private final Repos.Users users;
    private final Mailer mailer;
    private final ObjectMapper json = new ObjectMapper();
    private ThreadPoolExecutor pool;
    private Path uploads;

    public CheckService(Repos.Checks checks, AppProps props, Vault vault, Repos.Files files, Repos.Users users, Mailer mailer) {
        this.checks = checks; this.props = props; this.vault = vault; this.files = files; this.users = users; this.mailer = mailer;
    }

    // ------------------------------------------------------------------ live wait time
    /** the steps of a check, in order, as the progress panel names them */
    public static final List<String> STAGES = List.of("read", "find", "check");
    /** seconds each step has taken lately on this server (a running average), seeded with guesses */
    private final Map<String, Double> stageSecs = new ConcurrentHashMap<>(Map.of("read", 3.0, "find", 30.0, "check", 3.0));
    private final Map<String, Double> rulesFindSecs = new ConcurrentHashMap<>(Map.of("find", 2.0));

    private boolean aiOn() { return props.aiUrl() != null && !props.aiUrl().isBlank(); }

    double avg(String stage) { return stage.equals("find") && !aiOn() ? rulesFindSecs.get("find") : stageSecs.get(stage); }

    private void learn(String stage, double secs, boolean rules) {
        Map<String, Double> m = stage.equals("find") && rules ? rulesFindSecs : stageSecs;
        m.merge(stage, secs, (old, x) -> old * 0.7 + Math.min(x, 600) * 0.3);
    }

    private void stage(CheckJob j, String s) {
        Instant now = Instant.now();
        if (j.stage != null && j.stageStartedAt != null)
            learn(j.stage, Duration.between(j.stageStartedAt, now).toMillis() / 1000.0, j.stage.equals("find") && !aiOn());
        j.stage = s; j.stageStartedAt = now;
        keepNotify(j);
        checks.save(j);
    }

    /** the owner can tick "email me" while a check runs, so take that choice from the database before saving */
    private void keepNotify(CheckJob j) { checks.findById(j.id).ifPresent(x -> j.notify = x.notify); }

    /** Where a check is and about how many seconds are left; empty once it has finished. */
    public record Progress(String stage, int step, int steps, int secondsLeft, long ahead) { }

    public Optional<Progress> progress(CheckJob j) {
        if (j.status == CheckJob.Status.DONE || j.status == CheckJob.Status.FAILED) return Optional.empty();
        double whole = STAGES.stream().mapToDouble(this::avg).sum();
        if (j.status == CheckJob.Status.QUEUED) {
            long ahead = checks.countAhead(j.createdAt);
            double rounds = Math.ceil(ahead / (double) Math.max(1, props.workers()));
            return Optional.of(new Progress("wait", 0, STAGES.size(), (int) Math.ceil(rounds * whole + whole), ahead));
        }
        String s = j.stage == null ? "read" : j.stage;
        int i = Math.max(0, STAGES.indexOf(s));
        double in = j.stageStartedAt == null ? 0 : Duration.between(j.stageStartedAt, Instant.now()).toMillis() / 1000.0;
        double left = Math.max(1, avg(s) - in);
        for (int k = i + 1; k < STAGES.size(); k++) left += avg(STAGES.get(k));
        return Optional.of(new Progress(s, i + 1, STAGES.size(), (int) Math.ceil(left), 0));
    }

    // ------------------------------------------------------------------ email when ready
    /** at most this many "check ready" emails a day in all, so sign-in emails keep most of the free 300 */
    public static final int MAX_READY_EMAILS_PER_DAY = 40;

    public void setNotify(CheckJob j, boolean on) { checks.setNotify(j.id, on); }

    private void notifyOwner(CheckJob j) {
        if (!Boolean.TRUE.equals(j.notify) || j.notifiedAt != null) return;
        try {
            if (checks.countByNotifiedAtAfter(Instant.now().minus(Duration.ofDays(1))) >= MAX_READY_EMAILS_PER_DAY) {
                log.warn("ready-email limit reached; not emailing for check {}", j.id); return;
            }
            String to = users.findById(j.userId).map(u -> u.email).orElse(null);
            if (to == null) return;
            j.notifiedAt = Instant.now();
            mailer.sendCheckReady(to, j.reportName, j.status == CheckJob.Status.DONE, j.matched, j.wrong, j.notChecked,
                    props.baseUrl().replaceAll("/$", "") + "/app.html#" + j.id);
        } catch (Exception e) { log.warn("could not send the ready email for check {}: {}", j.id, e.getMessage()); }
    }

    @PostConstruct
    void start() throws IOException {
        uploads = Path.of(props.dataDir()).resolve("uploads");
        Files.createDirectories(uploads);
        // opened copies left over from a crash are never kept; sealed files follow the 24-hour rule
        try (var st = Files.list(uploads)) { st.forEach(CheckService::deleteTree); }
        cleanUp();
        for (CheckJob j : checks.findByStatusIn(List.of(CheckJob.Status.QUEUED, CheckJob.Status.RUNNING))) {
            j.status = CheckJob.Status.FAILED; j.error = "The app restarted before this check ran. Please upload again."; checks.save(j);
        }
        pool = new ThreadPoolExecutor(props.workers(), props.workers(), 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(props.queueSize()));
    }

    @PreDestroy void stop() { pool.shutdownNow(); }

    public static String ext(String name) {
        int i = name == null ? -1 : name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Checks that a file's first bytes match its type: .pdf files start with %PDF, .docx and .xlsx are zip files,
     * and .txt, .md and .csv must be text with no zero bytes. Old .xls/.xlsm/.docm files (which can hold macros)
     * are never accepted; macros are never run either way.
     */
    public static boolean looksLike(String ext, byte[] b) {
        if (b == null || b.length == 0) return false;
        switch (ext) {
            case "pdf": return b.length > 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
            case "docx": case "xlsx": return b.length > 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
            case "txt": case "md": case "csv":
                for (int i = 0; i < Math.min(b.length, 1 << 20); i++) if (b[i] == 0) return false;
                return true;
            default: return false;
        }
    }

    public static String safeName(String n) {
        String base = Path.of(n == null ? "file" : n.replace('\\', '/')).getFileName().toString();
        base = base.replaceAll("[^A-Za-z0-9._ -]", "_");
        return base.length() > 80 ? base.substring(base.length() - 80) : base;
    }

    public long usedThisMonth(UUID user) {
        Instant since = YearMonth.now(ZoneOffset.UTC).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        return checks.countUsedSince(user, since);
    }

    public synchronized CheckJob submit(UUID user, Upload report, List<Upload> sheets) throws IOException { return submit(user, report, sheets, false); }

    public synchronized CheckJob submit(UUID user, Upload report, List<Upload> sheets, boolean notify) throws IOException {
        if (usedThisMonth(user) >= props.freeChecksPerMonth())
            throw new QuotaException("You've used your " + props.freeChecksPerMonth() + " free checks this month.");
        if (checks.countWaiting(user) >= 2) throw new BusyException("You already have 2 checks waiting. Try again when they finish.");
        CheckJob j = new CheckJob();
        j.userId = user;
        j.reportName = safeName(report.name());
        j.reportSha256 = Hashes.sha256(report.data());
        ArrayNode sh = json.createArrayNode();
        List<StoredFile> stored = new ArrayList<>();
        try {
            stored.add(stored(j.id, "report." + ext(report.name()), report.data()));
            int i = 0;
            for (Upload s : sheets) {
                sh.addObject().put("name", safeName(s.name())).put("sha256", Hashes.sha256(s.data()));
                // keep the sheet's own name (it names the table) but in a folder of its own
                stored.add(stored(j.id, "s" + (i++) + "/" + safeName(s.name()), s.data()));
            }
        } catch (Exception e) { throw new IOException("could not store the files", e); }
        j.sheetsJson = sh.toString();
        j.notify = notify;
        checks.save(j);
        files.saveAll(stored);
        try { pool.execute(() -> run(j.id)); }
        catch (RejectedExecutionException e) {
            files.deleteForCheck(j.id); checks.delete(j);
            throw new BusyException("The checker is busy right now. Please try again in a minute.");
        }
        return j;
    }

    private StoredFile stored(UUID checkId, String path, byte[] data) throws Exception {
        StoredFile f = new StoredFile();
        f.checkId = checkId; f.path = path; f.sealed = vault.seal(data);
        return f;
    }

    /** the files of a check, opened (decrypted) into a temporary folder that the caller must delete */
    private record Opened(Path dir, Path report, List<Path> sheets) { }

    private Opened open(UUID id) throws Exception {
        List<StoredFile> all = files.findByCheckId(id);
        if (all.isEmpty()) throw new NoSuchFileException("files already deleted");
        Path tmp = uploads.resolve("open-" + UUID.randomUUID());
        Path report = null;
        List<Path> sheets = new ArrayList<>();
        all.sort(Comparator.comparing(f -> f.path));
        try {
            for (StoredFile f : all) {
                Path out = tmp.resolve(f.path).normalize();
                if (!out.startsWith(tmp)) throw new IOException("bad stored path");
                Files.createDirectories(out.getParent());
                Files.write(out, vault.open(f.sealed));
                if (!f.path.contains("/")) report = out; else sheets.add(out);
            }
        } catch (Exception e) { deleteTree(tmp); throw e; }
        return new Opened(tmp, report, sheets);
    }

    private void run(UUID id) {
        CheckJob j = checks.findById(id).orElseThrow();
        j.status = CheckJob.Status.RUNNING; j.startedAt = Instant.now();
        stage(j, "read");
        Opened o = null;
        try (SheetStore store = new SheetStore()) {
            o = open(id);
            for (Path s : o.sheets) store.load(s);
            if (store.tables.isEmpty())
                throw new SheetStore.TooBig("None of the spreadsheets has a row of column names with data under it, so there's nothing to check against.");
            Report r = new Report(j.reportName, ReportReader.read(o.report));
            List<Planned> plans;
            String writer;
            boolean useAi = aiOn();
            stage(j, "find");
            // only the test runner sets this, so the flow tests can see a check while it is still running
            long testDelay = Long.getLong("tallyproof.testDelayMs", 0L);
            if (testDelay > 0) Thread.sleep(Math.min(testDelay, 5_000));
            if (useAi) {
                try {
                    LlmWriter w = new LlmWriter(props.aiUrl(), props.aiModel(), props.aiKey());
                    plans = w.write(r, store); writer = w.name();
                } catch (Exception e) {
                    log.warn("AI step failed, using rules: {}", e.getMessage());
                    plans = new RuleWriter().write(r, store); writer = "rules (the AI could not be reached)";
                }
            } else { plans = new RuleWriter().write(r, store); writer = "rules (no AI)"; }
            stage(j, "check");
            List<Result> res = new Checker(store).check(r, plans);
            j.writer = writer;
            j.resultsJson = toJson(res).toString();
            j.matched = (int) res.stream().filter(x -> x.verdict == Result.Verdict.MATCHED).count();
            j.wrong = (int) res.stream().filter(x -> x.verdict == Result.Verdict.WRONG).count();
            j.notChecked = res.size() - j.matched - j.wrong;
            j.status = CheckJob.Status.DONE;
        } catch (Exception e) {
            log.warn("check {} failed", id, e);
            j.status = CheckJob.Status.FAILED;
            j.error = friendly(e);
        } finally {
            if (o != null) deleteTree(o.dir);
            if (j.status == CheckJob.Status.FAILED) files.deleteForCheck(id);
            Instant now = Instant.now();
            if (j.status == CheckJob.Status.DONE && j.stage != null && j.stageStartedAt != null)
                learn(j.stage, Duration.between(j.stageStartedAt, now).toMillis() / 1000.0, false);
            j.finishedAt = now;
            j.stage = null;
            keepNotify(j);
            checks.save(j);
            notifyOwner(j);
            if (j.notifiedAt != null) checks.save(j);
        }
    }

    /** a message safe to show: our own plain messages pass through, anything else (paths, library errors) does not */
    static String friendly(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SheetStore.TooBig || t instanceof ReportReader.Unreadable) return t.getMessage();
            if (t instanceof java.nio.charset.MalformedInputException) return "A .csv file isn't plain text (UTF-8). Save it again as CSV UTF-8.";
            if (t instanceof org.apache.poi.EncryptedDocumentException) return "A file is locked with a password. Please upload an unlocked copy.";
            String n = t.getClass().getName();
            if (n.contains("ZipBomb") || (t.getMessage() != null && t.getMessage().toLowerCase(Locale.ROOT).contains("zip bomb")))
                return "A file unpacks to far more data than it looks, so it was refused.";
        }
        return "We couldn't read these files. Check that each one opens normally and isn't damaged.";
    }

    public boolean filesKept(CheckJob j) { return files.existsByCheckId(j.id); }

    public void deleteFiles(CheckJob j) { files.deleteForCheck(j.id); }

    /** "Fix": run the user's own recipe for one figure on the kept files and update that figure's verdict. */
    public synchronized JsonNode fix(CheckJob j, int n, JsonNode recipe) throws Exception {
        ArrayNode all = (ArrayNode) results(j);
        if (n < 0 || n >= all.size()) throw new IllegalArgumentException("no such figure");
        ObjectNode fig = (ObjectNode) all.get(n);
        Opened o = open(j.id);
        try (SheetStore store = new SheetStore()) {
            for (Path s : o.sheets) store.load(s);
            Report r = new Report(j.reportName, ReportReader.read(o.report));
            Planned p = new Planned(fig.get("sentence").asInt(), fig.get("figure").asText(), "fixed by you", recipe, null);
            Result res = new Checker(store).check(r, List.of(p)).stream()
                    .filter(x -> x.figure.sentence == p.sentence && p.text.equals(x.figure.text) && x.label != null).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("figure not found"));
            ObjectNode upd = (ObjectNode) toJson(List.of(res)).get(0);
            upd.put("n", n);
            upd.put("fixed", true);
            all.set(n, upd);
        } finally { deleteTree(o.dir); }
        j.resultsJson = all.toString();
        j.matched = 0; j.wrong = 0; j.notChecked = 0;
        for (JsonNode x : all) switch (x.get("verdict").asText()) { case "MATCHED" -> j.matched++; case "WRONG" -> j.wrong++; default -> j.notChecked++; }
        checks.save(j);
        return all.get(n);
    }

    /** opening the files means loading them into memory, so only a few such looks run at once on the small server */
    private final Semaphore looks = new Semaphore(2);

    private <T> T withSheets(CheckJob j, java.util.function.Function<SheetStore, T> f) throws Exception {
        if (!looks.tryAcquire(20, TimeUnit.SECONDS)) throw new BusyException("The checker is busy right now. Please try again in a minute.");
        Opened o = null;
        try (SheetStore store = new SheetStore()) {
            o = open(j.id);
            for (Path s : o.sheets) store.load(s);
            return f.apply(store);
        } finally { if (o != null) deleteTree(o.dir); looks.release(); }
    }

    /** The tables and columns of a check's sheets, for the drop-downs of the plain-steps recipe editor. */
    public JsonNode columns(CheckJob j) throws Exception {
        return withSheets(j, store -> {
            ArrayNode a = json.createArrayNode();
            for (SheetStore.Table t : store.tables.values()) {
                ObjectNode o = a.addObject();
                o.put("name", t.name).put("source", t.source.length() > 120 ? t.source.substring(0, 120) : t.source).put("rows", t.rows);
                ArrayNode cols = o.putArray("columns");
                for (SheetStore.Column c : t.columns) {
                    ObjectNode co = cols.addObject().put("name", c.name).put("header", c.header).put("numeric", c.numeric);
                    if (!c.numeric) { ArrayNode v = co.putArray("values"); c.sampleValues.stream().limit(60).forEach(v::add); }
                }
            }
            return a;
        });
    }

    /** The rows each part of a recipe reads (the figure's own recipe, or one being edited), at most 100 per part. */
    public JsonNode rowsUsed(CheckJob j, JsonNode recipe) throws Exception {
        return withSheets(j, store -> {
            try {
                ArrayNode a = json.createArrayNode();
                for (RecipeRunner.Part p : new RecipeRunner(store).rowsUsed(recipe, 100)) {
                    ObjectNode o = a.addObject();
                    o.put("role", p.role).put("words", p.words).put("table", p.table).put("total", p.total).put("leftOutTotals", p.leftOutTotals);
                    if (p.column != null) o.put("column", p.column);
                    ArrayNode h = o.putArray("headers"); p.headers.forEach(h::add);
                    ArrayNode cn = o.putArray("columnNames"); p.shownColumns.forEach(cn::add);
                    o.put("hiddenColumns", p.hiddenColumns);
                    ArrayNode rows = o.putArray("rows");
                    for (List<String> r : p.rows) { ArrayNode row = rows.addArray(); r.forEach(row::add); }
                }
                return a;
            } catch (com.tallyproof.recipe.RecipeError e) { throw new IllegalArgumentException(e.getMessage()); }
        });
    }

    /**
     * Sealed files are deleted 24 hours after upload. Runs once an hour, so a free database that
     * sleeps when idle is woken only briefly (files can therefore stay up to 25 hours).
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void cleanUp() {
        try { files.deleteOlderThan(Instant.now().minus(KEEP_FILES)); }
        catch (Exception e) { log.warn("file clean-up failed: {}", e.getMessage()); }
    }

    ArrayNode toJson(List<Result> res) {
        ArrayNode a = json.createArrayNode();
        int n = 0;
        for (Result x : res) {
            ObjectNode o = a.addObject();
            o.put("n", n++);
            o.put("sentence", x.figure.sentence);
            o.put("sentenceText", x.sentenceText);
            o.put("figure", x.figure.text);
            o.put("start", x.figure.start).put("end", x.figure.end);
            o.put("verdict", x.verdict.name());
            if (x.computed != null) o.put("sourceValue", show(x.computed));
            if (x.note != null) o.put("note", x.note);
            if (x.label != null) o.put("label", x.label);
            if (x.recipe != null) { o.set("recipe", x.recipe); o.put("recipeWords", RecipeWords.say(x.recipe)); }
            ArrayNode c = o.putArray("cells"); x.cells.forEach(c::add);
        }
        return a;
    }

    static String show(BigDecimal v) {
        BigDecimal r = v.round(new MathContext(10));
        if (r.scale() > 4) r = r.setScale(4, java.math.RoundingMode.HALF_UP);
        return r.stripTrailingZeros().toPlainString();
    }

    public static void deleteTree(Path p) {
        try {
            if (!Files.exists(p)) return;
            try (var st = Files.walk(p)) { st.sorted(Comparator.reverseOrder()).forEach(x -> { try { Files.delete(x); } catch (IOException ignored) { } }); }
        } catch (IOException ignored) { }
    }

    public JsonNode results(CheckJob j) {
        try { return j.resultsJson == null ? json.createArrayNode() : json.readTree(j.resultsJson); }
        catch (Exception e) { return json.createArrayNode(); }
    }
}
