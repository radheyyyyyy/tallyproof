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
import com.tallyproof.engine.Corrector;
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

    public synchronized CheckJob submit(UUID user, Upload report, List<Upload> sheets) throws IOException { return submit(user, report, sheets, false, null, null); }

    public static final Set<String> STRICTNESS = Set.of("exact", "half", "two");

    /**
     * A new check. previous, when given, is an earlier check of the same person that this report replaces;
     * with no sheets uploaded, its spreadsheets are used again (while they are still kept).
     */
    public CheckJob submit(UUID user, Upload report, List<Upload> sheets, boolean notify, String strictness, CheckJob previous) throws IOException {
        return submit(user, report, sheets, notify, strictness, previous, null, null);
    }

    /** the most checks one person may have waiting or running at once (several reports can be sent together) */
    public static final int MAX_WAITING = 5;

    /** sheetsFrom: another check of the same person whose spreadsheets this report is checked against (many reports at once) */
    public synchronized CheckJob submit(UUID user, Upload report, List<Upload> sheets, boolean notify, String strictness, CheckJob previous,
                                        CheckJob sheetsFrom, String client) throws IOException {
        if (previous != null && !previous.userId.equals(user)) throw new IllegalArgumentException("no such check");
        if (sheetsFrom != null && !sheetsFrom.userId.equals(user)) throw new IllegalArgumentException("no such check");
        CheckJob source = previous != null ? previous : sheetsFrom;
        List<StoredFile> reused = List.of();
        if (sheets.isEmpty()) {
            if (source == null) throw new IllegalArgumentException("Add 1 to " + MAX_SHEETS + " spreadsheets (.xlsx or .csv).");
            reused = files.findSheetsOf(source.id);
            if (reused.isEmpty()) throw new IllegalArgumentException("The earlier check's spreadsheets were deleted, so add them again.");
        }
        if (usedThisMonth(user) >= props.freeChecksPerMonth())
            throw new QuotaException("You've used your " + props.freeChecksPerMonth() + " free checks this month.");
        if (checks.countWaiting(user) >= MAX_WAITING) throw new BusyException("You already have " + MAX_WAITING + " checks waiting. Try again when they finish.");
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
            for (StoredFile old : reused) {   // the same sealed bytes, filed under the new check
                StoredFile f = new StoredFile(); f.checkId = j.id; f.path = old.path; f.sealed = old.sealed; stored.add(f);
            }
            if (!reused.isEmpty()) sh = (ArrayNode) json.readTree(source.sheetsJson);
        } catch (Exception e) { throw new IOException("could not store the files", e); }
        j.sheetsJson = sh.toString();
        j.notify = notify;
        j.strictness = strictness != null && STRICTNESS.contains(strictness) ? strictness : "exact";
        if (previous != null) j.previousId = previous.id;
        j.client = cleanClient(client);
        if (j.client == null && previous != null) j.client = previous.client;
        event(j, previous == null ? "Uploaded " + j.reportName + (sheetsFrom != null && !reused.isEmpty() ? ", with the spreadsheets of " + sheetsFrom.reportName : "")
                : "Uploaded " + j.reportName + " as a new version of " + previous.reportName + (reused.isEmpty() ? "" : ", with the same spreadsheets"));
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
            int found = 0;
            FigureFinder ff = new FigureFinder();
            for (int i = 0; i < r.sentences.size(); i++) found += ff.find(i, r.sentences.get(i)).size();
            j.figuresFound = found;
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
            // the owner's own settings from the earlier version: a figure in the same place keeps its hand-set check
            Map<String, JsonNode> mine = new HashMap<>();
            Set<String> asideKeys = new HashSet<>();
            CheckJob prev = j.previousId == null ? null : checks.findById(j.previousId).filter(p -> p.userId.equals(j.userId)).orElse(null);
            if (prev != null) for (JsonNode f : results(prev)) {
                String k = key(f);
                if (f.path("fixed").asBoolean(false) && f.hasNonNull("recipe")) mine.putIfAbsent(k, f.get("recipe"));
                if (f.path("setAside").asBoolean(false)) asideKeys.add(k);
            }
            List<String> placeKeys = new ArrayList<>();   // key of each planned figure, in plan order
            if (!mine.isEmpty()) {
                List<Planned> kept = new ArrayList<>();
                for (Planned p : plans) {
                    String k = keyIn(r, p);
                    JsonNode rec = k == null ? null : mine.get(k);
                    kept.add(rec != null ? new Planned(p.sentence, p.text, REUSED, rec, null) : p);
                }
                // figures the writer skipped but the owner had set by hand
                Set<String> planned = new HashSet<>(); for (Planned p : kept) { String k = keyIn(r, p); if (k != null) planned.add(k); }
                for (int i = 0; i < r.sentences.size(); i++) for (Figure fg : ff.find(i, r.sentences.get(i))) {
                    String k = key(r.sentences.get(i), fg.start);
                    if (mine.containsKey(k) && planned.add(k)) kept.add(new Planned(i, fg.text, REUSED, mine.get(k), null));
                }
                plans = kept;
            }
            List<Result> res = new Checker(store, Checker.slackFor(j.strictness)).check(r, plans);
            j.writer = writer;
            ArrayNode out = toJson(res);
            int reusedN = 0;
            for (JsonNode x : out) {
                ObjectNode fo = (ObjectNode) x;
                if (REUSED.equals(fo.path("label").asText())) { fo.put("fixed", true).put("reused", true); reusedN++; }
                if (!asideKeys.isEmpty() && "NOT_CHECKED".equals(fo.path("verdict").asText()) && asideKeys.contains(key(fo))) { fo.put("setAside", true).put("reused", true); reusedN++; }
            }
            j.reusedCount = reusedN;
            j.resultsJson = out.toString();
            recount(j, out);
            j.status = CheckJob.Status.DONE;
            event(j, "Checked: " + j.matched + " match, " + j.wrong + " wrong, " + j.notChecked + " couldn't be checked");
            if (reusedN > 0) event(j, "Kept " + reusedN + (reusedN == 1 ? " figure" : " figures") + " checked your way, as in " + prev.reportName);
        } catch (Exception e) {
            log.warn("check {} failed", id, e);
            j.status = CheckJob.Status.FAILED;
            j.error = friendly(e);
            event(j, "Couldn't run: " + j.error);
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
            if (j.notifiedAt != null) { event(j, "Emailed you that it was ready"); checks.save(j); }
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
            Result res = new Checker(store, Checker.slackFor(j.strictness)).check(r, List.of(p)).stream()
                    .filter(x -> x.figure.sentence == p.sentence && p.text.equals(x.figure.text) && x.label != null).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("figure not found"));
            ObjectNode upd = (ObjectNode) toJson(List.of(res)).get(0);
            upd.put("n", n);
            upd.put("fixed", true);
            all.set(n, upd);
            event(j, "Changed how " + fig.path("figure").asText() + " is checked (" + word(fig.path("verdict").asText()) + " before, "
                    + word(upd.path("verdict").asText()) + " now) to: " + upd.path("recipeWords").asText());
        } finally { deleteTree(o.dir); }
        j.resultsJson = all.toString();
        recount(j, all);
        checks.save(j);
        return all.get(n);
    }

    // ------------------------------------------------------------------ history, review, strictness (batch 2)
    static String word(String verdict) { return switch (verdict) { case "MATCHED" -> "matched"; case "WRONG" -> "wrong"; default -> "not checked"; }; }

    /** adds a line to the check's history; at most 300 lines are kept */
    void event(CheckJob j, String what) {
        try {
            ArrayNode h = j.historyJson == null ? json.createArrayNode() : (ArrayNode) json.readTree(j.historyJson);
            h.addObject().put("at", Instant.now().toString()).put("what", what.length() > 400 ? what.substring(0, 400) : what);
            while (h.size() > 300) h.remove(0);
            j.historyJson = h.toString();
        } catch (Exception e) { log.warn("history: {}", e.getMessage()); }
    }

    public void logEvent(CheckJob j, String what) { event(j, what); checks.save(j); }

    public JsonNode history(CheckJob j) {
        try { return j.historyJson == null ? json.createArrayNode() : json.readTree(j.historyJson); } catch (Exception e) { return json.createArrayNode(); }
    }

    /** the owner ticks a figure as looked over, with an optional note; changing the recipe later clears the tick */
    public synchronized JsonNode review(CheckJob j, int n, boolean reviewed, String note) {
        ArrayNode all = (ArrayNode) results(j);
        if (n < 0 || n >= all.size()) throw new IllegalArgumentException("no such figure");
        ObjectNode f = (ObjectNode) all.get(n);
        String clean = note == null ? "" : note.replaceAll("[\\p{Cntrl}&&[^\n]]", "").trim();
        if (clean.length() > 300) clean = clean.substring(0, 300);
        f.put("reviewed", reviewed);
        if (reviewed) { f.put("reviewedAt", Instant.now().toString()); if (!clean.isEmpty()) f.put("reviewNote", clean); else f.remove("reviewNote"); }
        else { f.remove("reviewedAt"); f.remove("reviewNote"); }
        j.resultsJson = all.toString();
        event(j, (reviewed ? "Marked " : "Unmarked ") + f.path("figure").asText() + " as reviewed" + (reviewed && !clean.isEmpty() ? ": " + clean : ""));
        checks.save(j);
        return f;
    }

    /** checks every figure again with another strictness, keeping recipes, review ticks and notes */
    public synchronized void recheck(CheckJob j, String level) throws Exception {
        if (!STRICTNESS.contains(level)) throw new IllegalArgumentException("unknown strictness");
        ArrayNode before = (ArrayNode) results(j);
        int m0 = j.matched, w0 = j.wrong;
        List<Result> res = withSheets(j, store -> {
            try {
                Opened o = open(j.id);
                try {
                    Report r = new Report(j.reportName, ReportReader.read(o.report));
                    List<Planned> plans = new ArrayList<>();
                    for (JsonNode f : before) if (f.hasNonNull("recipe") && f.get("recipe").isObject())
                        plans.add(new Planned(f.get("sentence").asInt(), f.get("figure").asText(), f.path("label").asText(null), f.get("recipe"), null));
                    return new Checker(store, Checker.slackFor(level)).check(r, plans);
                } finally { deleteTree(o.dir); }
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
        Map<String, JsonNode> old = new HashMap<>();
        for (JsonNode f : before) old.put(f.get("sentence").asInt() + "|" + f.get("start").asInt() + "|" + f.get("figure").asText(), f);
        ArrayNode now = toJson(res);
        for (JsonNode x : now) {
            JsonNode o = old.get(x.get("sentence").asInt() + "|" + x.get("start").asInt() + "|" + x.get("figure").asText());
            if (o == null) continue;
            for (String k : List.of("fixed", "reviewed", "reviewedAt", "reviewNote")) if (o.has(k)) ((ObjectNode) x).set(k, o.get(k));
            if (o.has("setAside") && "NOT_CHECKED".equals(x.path("verdict").asText())) ((ObjectNode) x).set("setAside", o.get("setAside"));
            if (o.has("label") && !x.has("label")) ((ObjectNode) x).set("label", o.get("label"));
        }
        j.resultsJson = now.toString();
        recount(j, now);
        String name = switch (level) { case "half" -> "within 0.5%"; case "two" -> "within 2%"; default -> "exact to the digits written"; };
        event(j, "Checked again, " + name + ": " + m0 + " match and " + w0 + " wrong before, " + j.matched + " and " + j.wrong + " now");
        j.strictness = level;
        checks.save(j);
    }

    /** a first guess at where a figure comes from, by the built-in rules, for the person to confirm */
    public JsonNode guess(CheckJob j, int n) throws Exception {
        JsonNode figs = results(j);
        if (n < 0 || n >= figs.size()) throw new IllegalArgumentException("no such figure");
        JsonNode f = figs.get(n);
        Opened o = open(j.id);
        try {
            return withSheets(j, store -> {
                try {
                    Report r = new Report(j.reportName, ReportReader.read(o.report));
                    for (Planned p : new RuleWriter().write(r, store))
                        if (p.sentence == f.get("sentence").asInt() && f.get("figure").asText().equals(p.text) && p.recipe != null && p.recipe.isObject()) {
                            ObjectNode out = json.createObjectNode();
                            out.set("recipe", p.recipe);
                            out.put("words", RecipeWords.say(p.recipe));
                            try { out.put("value", show(new com.tallyproof.recipe.RecipeRunner(store).run(p.recipe))); } catch (Exception ignored) { }
                            return out;
                        }
                    return json.createObjectNode();
                } catch (Exception e) { throw new IllegalStateException(e); }
            });
        } finally { deleteTree(o.dir); }
    }

    /** the owner says a number isn't a figure to check (a page number, a phone number); it is set aside, not counted */
    public synchronized JsonNode setAside(CheckJob j, int n, boolean aside) {
        ArrayNode all = (ArrayNode) results(j);
        if (n < 0 || n >= all.size()) throw new IllegalArgumentException("no such figure");
        ObjectNode f = (ObjectNode) all.get(n);
        if (!"NOT_CHECKED".equals(f.path("verdict").asText())) throw new IllegalArgumentException("only figures that couldn't be checked can be set aside");
        if (aside) f.put("setAside", true); else f.remove("setAside");
        j.resultsJson = all.toString();
        recount(j, all);
        event(j, (aside ? "Set aside " : "Put back ") + f.path("figure").asText() + (aside ? " as not a figure to check" : ""));
        checks.save(j);
        return f;
    }

    /** matched, wrong and couldn't-check counts; figures set aside count in none of them */
    void recount(CheckJob j, JsonNode all) {
        j.matched = 0; j.wrong = 0; j.notChecked = 0;
        for (JsonNode x : all) {
            if (x.path("setAside").asBoolean(false)) continue;
            switch (x.get("verdict").asText()) { case "MATCHED" -> j.matched++; case "WRONG" -> j.wrong++; default -> j.notChecked++; }
        }
    }

    /** the report as text with every wrong figure swapped for the number the sheets give */
    public String corrected(CheckJob j) throws Exception {
        Opened o = open(j.id);
        try {
            Report r = new Report(j.reportName, ReportReader.read(o.report));
            Map<Integer, List<JsonNode>> bySentence = new TreeMap<>();
            for (JsonNode f : results(j)) if ("WRONG".equals(f.path("verdict").asText()) && f.hasNonNull("suggestion"))
                bySentence.computeIfAbsent(f.get("sentence").asInt(), k -> new ArrayList<>()).add(f);
            Map<Integer, String> replaced = new HashMap<>();
            for (var e : bySentence.entrySet()) {
                if (e.getKey() < 0 || e.getKey() >= r.sentences.size()) continue;
                String s = r.sentences.get(e.getKey());
                List<JsonNode> fs = e.getValue();
                fs.sort(Comparator.comparingInt((JsonNode f) -> f.get("start").asInt()).reversed());
                for (JsonNode f : fs) {
                    int a = f.get("start").asInt(), b = f.get("end").asInt();
                    if (a >= 0 && b <= s.length() && a < b && s.substring(a, b).trim().equals(f.get("figure").asText()))
                        s = s.substring(0, a) + f.get("suggestion").asText() + s.substring(b);
                }
                replaced.put(e.getKey(), s);
            }
            return r.rebuild(replaced);
        } finally { deleteTree(o.dir); }
    }

    /** what changed against the earlier version: fixed, still wrong, newly wrong (figures matched by their sentence) */
    public JsonNode compare(CheckJob j, CheckJob prev) {
        ObjectNode out = json.createObjectNode();
        out.putObject("previous").put("id", prev.id.toString()).put("report", prev.reportName).put("createdAt", prev.createdAt.toString())
                .put("matched", prev.matched).put("wrong", prev.wrong).put("notChecked", prev.notChecked);
        Map<String, Deque<JsonNode>> old = new HashMap<>();
        for (JsonNode f : results(prev)) old.computeIfAbsent(key(f), k -> new ArrayDeque<>()).add(f);
        ArrayNode fixed = out.putArray("fixed"), still = out.putArray("stillWrong"), fresh = out.putArray("newWrong");
        int same = 0, added = 0;
        for (JsonNode f : results(j)) {
            Deque<JsonNode> q = old.get(key(f));
            JsonNode was = q == null ? null : q.poll();
            String now = f.path("verdict").asText();
            ObjectNode row = json.createObjectNode().put("n", f.get("n").asInt()).put("figure", f.path("figure").asText());
            if (was == null) { added++; if (now.equals("WRONG")) fresh.add(row.put("why", "new in this version")); continue; }
            row.put("before", was.path("figure").asText());
            String then = was.path("verdict").asText();
            if (then.equals("WRONG") && now.equals("MATCHED")) fixed.add(row);
            else if (then.equals("WRONG") && now.equals("WRONG")) still.add(row);
            else if (!then.equals("WRONG") && now.equals("WRONG")) fresh.add(row.put("why", "was " + word(then) + " before"));
            else same++;
        }
        int gone = 0; for (Deque<JsonNode> q : old.values()) gone += q.size();
        out.put("unchanged", same).put("added", added).put("removed", gone);
        return out;
    }

    static final String REUSED = "kept from your earlier version";

    /** a figure's place in the report, ignoring the numbers and month names, so "rose 12% in May" and "rose 14% in June" are the same place */
    static String key(JsonNode f) { return key(f.path("sentenceText").asText(), f.path("start").asInt(-1)); }

    static String key(String s, int a) {
        String before = a >= 0 && a <= s.length() ? s.substring(0, a) : s;
        return before.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\b", "@")
                .replaceAll("[\\d.,%$€£₹-]+", "#").replaceAll("\\s+", " ").trim();
    }

    /** the place of a planned figure, found by its text in its sentence */
    static String keyIn(Report r, Planned p) {
        if (p.sentence < 0 || p.sentence >= r.sentences.size() || p.text == null) return null;
        String s = r.sentences.get(p.sentence);
        int a = s.indexOf(p.text);
        return a < 0 ? null : key(s, a);
    }

    /** a client or project name: trimmed, plain characters, at most 80; empty means none */
    public static String cleanClient(String c) {
        if (c == null) return null;
        String t = c.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        return t.length() > 80 ? t.substring(0, 80).trim() : t;
    }

    public void setClient(CheckJob j, String client) {
        String c = cleanClient(client);
        if (java.util.Objects.equals(c, j.client)) return;
        event(j, c == null ? "Removed the client" : "Filed under " + c);
        j.client = c;
        checks.save(j);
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
            if (x.cause != null) o.put("cause", x.cause);
            if (x.wider != null && x.widerRecipe != null) { o.put("widerValue", show(x.wider)); o.set("widerRecipe", x.widerRecipe); o.put("widerWords", RecipeWords.say(x.widerRecipe)); }
            BigDecimal off = offBy(x);
            if (off != null) o.put("offBy", off.doubleValue());
            if (x.suggestion != null) {
                o.put("suggestion", x.suggestion);
                String fixed = Corrector.inSentence(x.sentenceText, x.figure, x.suggestion);
                if (fixed != null) o.put("suggestedSentence", fixed);
            }
            ArrayNode c = o.putArray("cells"); x.cells.forEach(c::add);
        }
        return a;
    }

    /** how far a wrong figure is from the sheets, in percent of the sheets' number (signs ignored for changes) */
    static BigDecimal offBy(Result x) {
        if (x.verdict != Result.Verdict.WRONG || x.figure == null || x.figure.value == null || x.computed == null) return null;
        BigDecimal a = x.figure.value, b = x.computed;
        if (x.recipe != null && Checker.isChange(x.recipe) && x.figure.signHint == 0) { a = a.abs(); b = b.abs(); }
        if (b.signum() == 0) return null;
        return a.subtract(b).abs().divide(b.abs(), new MathContext(10)).multiply(BigDecimal.valueOf(100)).setScale(1, java.math.RoundingMode.HALF_UP);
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
