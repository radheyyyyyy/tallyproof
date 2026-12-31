package com.tallyproof.web.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.web.AppProps;
import com.tallyproof.web.model.*;
import com.tallyproof.web.service.*;
import jakarta.servlet.http.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.Duration;
import java.util.*;

@RestController
public class Api {
    private final AuthService auth; private final CheckService checks; private final ProofService proofs;
    private final Repos.Users users; private final Repos.Checks checkRepo; private final Repos.Proofs proofRepo;
    private final RateLimiter limiter; private final AppProps props;
    private final ObjectMapper json = new ObjectMapper();

    public Api(AuthService auth, CheckService checks, ProofService proofs, Repos.Users users, Repos.Checks checkRepo,
               Repos.Proofs proofRepo, RateLimiter limiter, AppProps props) {
        this.auth = auth; this.checks = checks; this.proofs = proofs; this.users = users; this.checkRepo = checkRepo;
        this.proofRepo = proofRepo; this.limiter = limiter; this.props = props;
    }

    static ResponseEntity<Map<String, Object>> err(HttpStatus s, String m) { return ResponseEntity.status(s).body(Map.of("error", m)); }
    /** recipe messages are ours, but a database message can follow "query failed:", so keep only the first part */
    static String clean(String m) {
        if (m == null) return "";
        int i = m.indexOf("query failed");
        String x = i >= 0 ? "the query failed" : m;
        return x.length() > 200 ? x.substring(0, 200) : x;
    }

    static UUID user(HttpServletRequest r) { return (UUID) r.getAttribute(Guard.USER); }

    // ------------------------------------------------------------------ sign-in

    @PostMapping("/api/auth/request")
    public ResponseEntity<?> requestLink(@RequestBody Map<String, String> body, HttpServletRequest req) {
        String email = AuthService.cleanEmail(body.get("email"));
        if (email == null) return err(HttpStatus.BAD_REQUEST, "Please enter a valid email address.");
        if (!limiter.allow("link-ip:" + req.getAttribute("tp.ip"), 5, 600_000) || !limiter.allow("link-mail:" + email, 3, 600_000))
            return err(HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in emails. Please wait 10 minutes.");
        try { auth.requestLink(email); }
        catch (IllegalStateException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/auth/verify")
    public ResponseEntity<?> verify(@RequestBody Map<String, String> body, HttpServletRequest req, HttpServletResponse res) {
        if (!limiter.allow("verify-ip:" + req.getAttribute("tp.ip"), 20, 600_000)) return err(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Please wait 10 minutes.");
        Optional<String> sid = auth.useLink(body.get("token"));
        if (sid.isEmpty()) return err(HttpStatus.BAD_REQUEST, "This sign-in link has expired or was already used. Please ask for a new one.");
        ResponseCookie c = ResponseCookie.from(Guard.COOKIE, sid.get()).httpOnly(true).secure(props.secureCookies())
                .sameSite("Lax").path("/").maxAge(AuthService.SESSION_LIFE).build();
        res.addHeader(HttpHeaders.SET_COOKIE, c.toString());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/auth/code")
    public ResponseEntity<?> code(@RequestBody Map<String, String> body, HttpServletRequest req, HttpServletResponse res) {
        String email = AuthService.cleanEmail(body.get("email"));
        if (email == null) return err(HttpStatus.BAD_REQUEST, "Please enter the email you asked for the code with.");
        if (!limiter.allow("code-ip:" + req.getAttribute("tp.ip"), 20, 600_000) || !limiter.allow("code-mail:" + email, 10, 600_000))
            return err(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Please wait 10 minutes, or use the link in the email.");
        Optional<String> sid = auth.useCode(email, body.get("code"));
        if (sid.isEmpty()) return err(HttpStatus.BAD_REQUEST, "That code didn't work. Check the newest email from Tallyproof, or ask for a new code.");
        ResponseCookie c = ResponseCookie.from(Guard.COOKIE, sid.get()).httpOnly(true).secure(props.secureCookies())
                .sameSite("Lax").path("/").maxAge(AuthService.SESSION_LIFE).build();
        res.addHeader(HttpHeaders.SET_COOKIE, c.toString());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/auth/logout")
    public ResponseEntity<?> logout(HttpServletRequest req, HttpServletResponse res) {
        auth.signOut(Guard.cookie(req));
        res.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(Guard.COOKIE, "").path("/").maxAge(0).build().toString());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/api/me")
    public Map<String, Object> me(HttpServletRequest req) {
        UUID u = user(req);
        java.time.Instant since = java.time.YearMonth.now(java.time.ZoneOffset.UTC).atDay(1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        List<Object[]> t = checkRepo.figureTotalsSince(u, since);
        Object[] row = t.isEmpty() ? new Object[]{0L, 0L, 0L} : t.get(0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("email", users.findById(u).map(x -> x.email).orElse(""));
        m.put("used", checks.usedThisMonth(u));
        m.put("limit", props.freeChecksPerMonth());
        m.put("ai", props.aiUrl() != null && !props.aiUrl().isBlank());
        m.put("month", Map.of("matched", ((Number) row[0]).longValue(), "wrong", ((Number) row[1]).longValue(), "notChecked", ((Number) row[2]).longValue()));
        return m;
    }

    // ------------------------------------------------------------------ checks

    @PostMapping(value = "/api/checks", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> upload(@RequestParam("report") MultipartFile report,
                                    @RequestParam(value = "sheets", required = false) List<MultipartFile> sheets,
                                    @RequestParam(value = "notify", required = false) String notify,
                                    @RequestParam(value = "strictness", required = false) String strictness,
                                    @RequestParam(value = "previous", required = false) String previous,
                                    @RequestParam(value = "sameSheetsAs", required = false) String sameSheetsAs,
                                    @RequestParam(value = "client", required = false) String client,
                                    HttpServletRequest req) throws Exception {
        if (report.isEmpty() || !CheckService.REPORT_TYPES.contains(CheckService.ext(report.getOriginalFilename())))
            return err(HttpStatus.BAD_REQUEST, "The report must be a .pdf, .docx, .txt or .md file.");
        if (strictness != null && !strictness.isBlank() && !CheckService.STRICTNESS.contains(strictness))
            return err(HttpStatus.BAD_REQUEST, "Pick how close the numbers must be: exact, within 0.5% or within 2%.");
        CheckJob prev = null;
        if (previous != null && !previous.isBlank()) {
            UUID pid;
            try { pid = UUID.fromString(previous.trim()); } catch (IllegalArgumentException e) { return err(HttpStatus.BAD_REQUEST, "That earlier check doesn't exist."); }
            Optional<CheckJob> p = mine(pid, req);
            if (p.isEmpty()) return err(HttpStatus.NOT_FOUND, "That earlier check doesn't exist.");
            prev = p.get();
            if (strictness == null || strictness.isBlank()) strictness = prev.strictness;
        }
        CheckJob from = null;
        if (sameSheetsAs != null && !sameSheetsAs.isBlank()) {
            UUID fid;
            try { fid = UUID.fromString(sameSheetsAs.trim()); } catch (IllegalArgumentException e) { return err(HttpStatus.BAD_REQUEST, "That earlier check doesn't exist."); }
            Optional<CheckJob> f = mine(fid, req);
            if (f.isEmpty()) return err(HttpStatus.NOT_FOUND, "That earlier check doesn't exist.");
            from = f.get();
        }
        if (client != null && client.length() > 200) return err(HttpStatus.BAD_REQUEST, "Keep the client or project name under 80 characters.");
        List<MultipartFile> real = sheets == null ? List.of() : sheets.stream().filter(f -> !f.isEmpty()).toList();
        if ((real.isEmpty() && prev == null && from == null) || real.size() > CheckService.MAX_SHEETS) return err(HttpStatus.BAD_REQUEST, "Add 1 to " + CheckService.MAX_SHEETS + " spreadsheets (.xlsx or .csv).");
        for (MultipartFile f : real) if (!CheckService.SHEET_TYPES.contains(CheckService.ext(f.getOriginalFilename())))
            return err(HttpStatus.BAD_REQUEST, "Spreadsheets must be .xlsx or .csv files: " + CheckService.safeName(f.getOriginalFilename()));
        byte[] reportBytes = report.getBytes();
        if (!CheckService.looksLike(CheckService.ext(report.getOriginalFilename()), reportBytes))
            return err(HttpStatus.BAD_REQUEST, "The report's contents don't match its file type: " + CheckService.safeName(report.getOriginalFilename()));
        List<CheckService.Upload> sh = new ArrayList<>();
        for (MultipartFile f : real) {
            byte[] b = f.getBytes();
            if (!CheckService.looksLike(CheckService.ext(f.getOriginalFilename()), b))
                return err(HttpStatus.BAD_REQUEST, "This file's contents don't match its file type: " + CheckService.safeName(f.getOriginalFilename()));
            sh.add(new CheckService.Upload(f.getOriginalFilename(), b));
        }
        try {
            CheckJob j = checks.submit(user(req), new CheckService.Upload(report.getOriginalFilename(), reportBytes), sh, "true".equals(notify), strictness, prev, from, client);
            return ResponseEntity.ok(Map.of("id", j.id.toString()));
        } catch (CheckService.QuotaException e) { return err(HttpStatus.PAYMENT_REQUIRED, e.getMessage()); }
        catch (CheckService.BusyException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (IllegalArgumentException e) { return err(HttpStatus.BAD_REQUEST, e.getMessage()); }
    }

    private ObjectNode summary(CheckJob j) {
        ObjectNode o = json.createObjectNode();
        o.put("id", j.id.toString()).put("status", j.status.name()).put("report", j.reportName)
                .put("createdAt", j.createdAt.toString()).put("matched", j.matched).put("wrong", j.wrong).put("notChecked", j.notChecked);
        if (j.error != null) o.put("error", j.error);
        o.put("notify", Boolean.TRUE.equals(j.notify));
        o.put("strictness", j.strictness == null ? "exact" : j.strictness);
        if (j.previousId != null) o.put("previousId", j.previousId.toString());
        if (j.notifiedAt != null) o.put("notifiedAt", j.notifiedAt.toString());
        if (j.figuresFound != null) o.put("figuresFound", j.figuresFound);
        if (j.client != null) o.put("client", j.client);
        if (j.reusedCount != null && j.reusedCount > 0) o.put("reused", j.reusedCount);
        checks.progress(j).ifPresent(p -> o.putObject("progress").put("stage", p.stage()).put("step", p.step()).put("steps", p.steps())
                .put("secondsLeft", p.secondsLeft()).put("ahead", p.ahead()));
        return o;
    }

    @GetMapping("/api/checks")
    public ArrayNode list(@RequestParam(value = "q", required = false) String q, @RequestParam(value = "client", required = false) String client, HttpServletRequest req) {
        ArrayNode a = json.createArrayNode();
        String qq = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (qq.length() > 100) qq = qq.substring(0, 100);
        qq = qq.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String cl = CheckService.cleanClient(client);
        List<CheckJob> found = qq.isEmpty() && cl == null ? checkRepo.findTop50ByUserIdOrderByCreatedAtDesc(user(req))
                : checkRepo.search(user(req), qq, cl == null ? "" : cl, org.springframework.data.domain.PageRequest.of(0, 100));
        for (CheckJob j : found) a.add(summary(j));
        return a;
    }

    /** the person's clients or projects, most recently used first, with how many checks each has */
    @GetMapping("/api/clients")
    public ArrayNode clients(HttpServletRequest req) {
        ArrayNode a = json.createArrayNode();
        for (Object[] r : checkRepo.clientsOf(user(req))) a.addObject().put("name", (String) r[0]).put("checks", ((Number) r[1]).longValue());
        return a;
    }

    @PostMapping("/api/checks/{id}/client")
    public ResponseEntity<?> client(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        Object c = body.get("client");
        if (c != null && !(c instanceof String)) return err(HttpStatus.BAD_REQUEST, "The client or project name must be text.");
        if (c != null && ((String) c).length() > 200) return err(HttpStatus.BAD_REQUEST, "Keep the client or project name under 80 characters.");
        checks.setClient(o.get(), (String) c);
        return ResponseEntity.ok(Map.of("client", o.get().client == null ? "" : o.get().client));
    }

    private Optional<CheckJob> mine(UUID id, HttpServletRequest req) {
        return checkRepo.findById(id).filter(j -> j.userId.equals(user(req)));
    }

    @GetMapping("/api/checks/{id}")
    public ResponseEntity<?> one(@PathVariable UUID id, HttpServletRequest req) throws Exception {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        CheckJob j = o.get();
        ObjectNode s = summary(j);
        s.put("writer", j.writer);
        s.put("reportSha256", j.reportSha256);
        s.set("sheets", json.readTree(j.sheetsJson));
        boolean kept = checks.filesKept(j);
        s.put("filesKept", kept);
        if (kept) s.put("filesDeletedBy", j.createdAt.plus(CheckService.KEEP_FILES).toString());
        JsonNode figs = checks.results(j);
        s.set("figures", figs);
        int reviewed = 0; for (JsonNode f : figs) if (f.path("reviewed").asBoolean(false)) reviewed++;
        s.put("reviewed", reviewed);
        s.set("history", checks.history(j));
        if (j.previousId != null && j.status == CheckJob.Status.DONE)
            checkRepo.findById(j.previousId).filter(p -> p.userId.equals(j.userId) && p.status == CheckJob.Status.DONE)
                    .ifPresent(p -> s.set("compare", checks.compare(j, p)));
        ArrayNode links = s.putArray("proofLinks");
        for (ProofLink p : proofRepo.findByCheckIdOrderByCreatedAtDesc(j.id))
            links.addObject().put("token", p.token).put("url", props.baseUrl().replaceAll("/$", "") + "/p/" + p.token)
                    .put("showNumbers", p.showNumbers).put("active", p.active && p.expiresAt.isAfter(java.time.Instant.now()))
                    .put("expires", p.expiresAt.toString());
        return ResponseEntity.ok(s);
    }

    @PostMapping("/api/checks/{id}/figures/{n}/fix")
    public ResponseEntity<?> fix(@PathVariable UUID id, @PathVariable int n, @RequestBody JsonNode body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status != CheckJob.Status.DONE) return err(HttpStatus.CONFLICT, "This check hasn't finished.");
        if (!checks.filesKept(o.get())) return err(HttpStatus.GONE, "The files were deleted, so this figure can't be re-checked. Upload them again.");
        JsonNode recipe = body.get("recipe");
        if (recipe == null || !recipe.isObject()) return err(HttpStatus.BAD_REQUEST, "The recipe must be a JSON object.");
        if (recipe.toString().length() > 20_000) return err(HttpStatus.BAD_REQUEST, "That recipe is too big.");
        try { return ResponseEntity.ok(checks.fix(o.get(), n, recipe)); }
        catch (com.tallyproof.recipe.RecipeError e) { return err(HttpStatus.BAD_REQUEST, "Couldn't run that recipe: " + clean(e.getMessage())); }
        catch (IllegalArgumentException e) { return err(HttpStatus.BAD_REQUEST, "Couldn't run that recipe: " + clean(e.getMessage())); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't run that recipe."); }
    }

    @PostMapping("/api/checks/{id}/notify")
    public ResponseEntity<?> notify(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        CheckJob j = o.get();
        if (j.status == CheckJob.Status.DONE || j.status == CheckJob.Status.FAILED)
            return err(HttpStatus.CONFLICT, "This check has already finished, so there's nothing to email.");
        checks.setNotify(j, Boolean.TRUE.equals(body.get("on")));
        return ResponseEntity.ok(Map.of("notify", Boolean.TRUE.equals(body.get("on"))));
    }

    /** checks that the check is the caller's, finished and still has its files; null means go ahead */
    private ResponseEntity<?> needFiles(Optional<CheckJob> o, HttpServletRequest req) {
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status != CheckJob.Status.DONE) return err(HttpStatus.CONFLICT, "This check hasn't finished.");
        if (!limiter.allow("look:" + user(req), 60, 60_000)) return err(HttpStatus.TOO_MANY_REQUESTS, "Too many looks at once. Please wait a minute.");
        if (!checks.filesKept(o.get())) return err(HttpStatus.GONE, "The files were deleted, so this needs them uploaded again.");
        return null;
    }

    @GetMapping("/api/checks/{id}/columns")
    public ResponseEntity<?> columns(@PathVariable UUID id, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        try { return ResponseEntity.ok(checks.columns(o.get())); }
        catch (CheckService.BusyException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't open the spreadsheets."); }
    }

    /** the rows behind a figure: its own recipe, or (POST) a recipe being edited, before re-checking with it */
    @GetMapping("/api/checks/{id}/figures/{n}/rows")
    public ResponseEntity<?> rows(@PathVariable UUID id, @PathVariable int n, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        JsonNode figs = checks.results(o.get());
        if (n < 0 || n >= figs.size()) return err(HttpStatus.NOT_FOUND, "No such figure.");
        JsonNode recipe = figs.get(n).get("recipe");
        if (recipe == null || !recipe.isObject()) return err(HttpStatus.BAD_REQUEST, "This figure has no recipe yet, so no rows were used.");
        return rowsFor(o.get(), recipe);
    }

    @PostMapping("/api/checks/{id}/rows")
    public ResponseEntity<?> rowsForRecipe(@PathVariable UUID id, @RequestBody JsonNode body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        JsonNode recipe = body.get("recipe");
        if (recipe == null || !recipe.isObject()) return err(HttpStatus.BAD_REQUEST, "The recipe must be a JSON object.");
        if (recipe.toString().length() > 20_000) return err(HttpStatus.BAD_REQUEST, "That recipe is too big.");
        return rowsFor(o.get(), recipe);
    }

    private ResponseEntity<?> rowsFor(CheckJob j, JsonNode recipe) {
        try { return ResponseEntity.ok(checks.rowsUsed(j, recipe)); }
        catch (CheckService.BusyException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (IllegalArgumentException e) { return err(HttpStatus.BAD_REQUEST, "Couldn't read those rows: " + clean(e.getMessage())); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't read those rows."); }
    }

    // ------------------------------------------------------------------ batch 2: review, strictness, downloads, compare

    @PostMapping("/api/checks/{id}/figures/{n}/review")
    public ResponseEntity<?> review(@PathVariable UUID id, @PathVariable int n, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status != CheckJob.Status.DONE) return err(HttpStatus.CONFLICT, "This check hasn't finished.");
        Object note = body.get("note");
        if (note != null && !(note instanceof String)) return err(HttpStatus.BAD_REQUEST, "The note must be text.");
        try { return ResponseEntity.ok(checks.review(o.get(), n, Boolean.TRUE.equals(body.get("reviewed")), (String) note)); }
        catch (IllegalArgumentException e) { return err(HttpStatus.NOT_FOUND, "No such figure."); }
    }

    @GetMapping("/api/checks/{id}/figures/{n}/guess")
    public ResponseEntity<?> guess(@PathVariable UUID id, @PathVariable int n, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        try { return ResponseEntity.ok(checks.guess(o.get(), n)); }
        catch (IllegalArgumentException e) { return err(HttpStatus.NOT_FOUND, "No such figure."); }
        catch (CheckService.BusyException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't make a guess for this figure."); }
    }

    @PostMapping("/api/checks/{id}/figures/{n}/set-aside")
    public ResponseEntity<?> setAside(@PathVariable UUID id, @PathVariable int n, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req); ResponseEntity<?> stop = finished(o); if (stop != null) return stop;
        try { return ResponseEntity.ok(checks.setAside(o.get(), n, !Boolean.FALSE.equals(body.get("aside")))); }
        catch (IllegalArgumentException e) { return err(e.getMessage().startsWith("only") ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND, e.getMessage().startsWith("only") ? "Only a figure that couldn't be checked can be set aside." : "No such figure."); }
    }

    @PostMapping("/api/checks/{id}/strictness")
    public ResponseEntity<?> strictness(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        Object level = body.get("level");
        if (!(level instanceof String l) || !CheckService.STRICTNESS.contains(l)) return err(HttpStatus.BAD_REQUEST, "Pick exact, within 0.5% or within 2%.");
        try { checks.recheck(o.get(), l); return ResponseEntity.ok(Map.of("matched", o.get().matched, "wrong", o.get().wrong, "notChecked", o.get().notChecked)); }
        catch (CheckService.BusyException e) { return err(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't check the figures again. Try again in a minute."); }
    }

    /** a file to download, named after the report, never cached */
    private ResponseEntity<byte[]> download(byte[] data, String type, CheckJob j, String suffix) {
        String base = CheckService.safeName(j.reportName).replaceAll("\\.[A-Za-z0-9]+$", "").replace(' ', '-');
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(base + "-" + suffix).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").header("X-Content-Type-Options", "nosniff").body(data);
    }

    private ResponseEntity<?> finished(Optional<CheckJob> o) {
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status != CheckJob.Status.DONE) return err(HttpStatus.CONFLICT, "This check hasn't finished.");
        return null;
    }

    @GetMapping("/api/checks/{id}/export.csv")
    public ResponseEntity<?> exportCsv(@PathVariable UUID id, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req); ResponseEntity<?> stop = finished(o); if (stop != null) return stop;
        return download(Exports.csv(checks.results(o.get())), "text/csv; charset=utf-8", o.get(), "tallyproof.csv");
    }

    @GetMapping("/api/checks/{id}/export.xlsx")
    public ResponseEntity<?> exportXlsx(@PathVariable UUID id, HttpServletRequest req) throws Exception {
        Optional<CheckJob> o = mine(id, req); ResponseEntity<?> stop = finished(o); if (stop != null) return stop;
        return download(Exports.xlsx(o.get(), checks.results(o.get())), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", o.get(), "tallyproof.xlsx");
    }

    @GetMapping("/api/checks/{id}/report.pdf")
    public ResponseEntity<?> pdf(@PathVariable UUID id, HttpServletRequest req) throws Exception {
        Optional<CheckJob> o = mine(id, req); ResponseEntity<?> stop = finished(o); if (stop != null) return stop;
        if (!limiter.allow("pdf:" + user(req), 20, 600_000)) return err(HttpStatus.TOO_MANY_REQUESTS, "Too many PDFs at once. Please wait a few minutes.");
        return download(PdfReport.make(o.get(), checks.results(o.get())), "application/pdf", o.get(), "marked-up.pdf");
    }

    @GetMapping("/api/checks/{id}/corrected.txt")
    public ResponseEntity<?> corrected(@PathVariable UUID id, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        ResponseEntity<?> stop = needFiles(o, req); if (stop != null) return stop;
        try { return download(checks.corrected(o.get()).getBytes(java.nio.charset.StandardCharsets.UTF_8), "text/plain; charset=utf-8", o.get(), "corrected.txt"); }
        catch (Exception e) { return err(HttpStatus.BAD_REQUEST, "Couldn't read the report to correct it."); }
    }

    @PostMapping("/api/checks/{id}/delete-files")
    public ResponseEntity<?> deleteFiles(@PathVariable UUID id, HttpServletRequest req) {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status == CheckJob.Status.QUEUED || o.get().status == CheckJob.Status.RUNNING)
            return err(HttpStatus.CONFLICT, "The files are still being checked. You can delete them once the check finishes.");
        checks.deleteFiles(o.get());
        checks.logEvent(o.get(), "Deleted the uploaded files");
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ------------------------------------------------------------------ proof links

    @PostMapping("/api/checks/{id}/proofs")
    public ResponseEntity<?> makeProof(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletRequest req) throws Exception {
        Optional<CheckJob> o = mine(id, req);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Check not found.");
        if (o.get().status != CheckJob.Status.DONE) return err(HttpStatus.CONFLICT, "This check hasn't finished.");
        ProofLink p = proofs.create(o.get(), checks.results(o.get()), Boolean.TRUE.equals(body.get("showNumbers")));
        checks.logEvent(o.get(), "Made a proof link" + (p.showNumbers ? " with the numbers shown" : " with the numbers hidden"));
        return ResponseEntity.ok(Map.of("token", p.token, "url", props.baseUrl().replaceAll("/$", "") + "/p/" + p.token));
    }

    @PostMapping("/api/proofs/{token}/off")
    public ResponseEntity<?> proofOff(@PathVariable String token, HttpServletRequest req) {
        Optional<ProofLink> o = proofRepo.findById(token).filter(p -> p.userId.equals(user(req)));
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "Link not found.");
        o.get().active = false;
        proofRepo.save(o.get());
        checkRepo.findById(o.get().checkId).ifPresent(j -> checks.logEvent(j, "Turned off a proof link"));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/api/proof/{token}")
    public ResponseEntity<?> proof(@PathVariable String token) {
        Optional<ProofLink> o = proofs.live(token);
        if (o.isEmpty()) return err(HttpStatus.NOT_FOUND, "This proof link doesn't exist, was turned off, or has expired.");
        ProofLink p = o.get();
        return ResponseEntity.ok(Map.of("record", p.record, "signature", p.signature, "algorithm", "Ed25519",
                "publicKey", proofs.publicKeyBase64(), "signatureValid", proofs.verify(p.record, p.signature)));
    }

    @GetMapping("/api/proof-key")
    public Map<String, String> key() { return Map.of("algorithm", "Ed25519", "publicKey", proofs.publicKeyBase64(), "format", "X.509 SubjectPublicKeyInfo, base64"); }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> tooBig() { return err(HttpStatus.PAYLOAD_TOO_LARGE, "Files are too large. Each file can be up to " + props.maxUploadMb() + " MB."); }
}
