package com.tallyproof.web.api;

import com.tallyproof.web.service.AuthService;
import com.tallyproof.web.service.RateLimiter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

/**
 * Runs before every request: safety headers on every page, a rate limit per address, a custom header
 * on every change (so other sites can't post forms here), and sign-in for the private API.
 */
@Component
@Order(1)
public class Guard implements Filter {
    public static final String COOKIE = "tp_session", USER = "tp.user";
    private static final Set<String> PUBLIC_API = Set.of("/api/auth/request", "/api/auth/verify", "/api/auth/code", "/api/proof-key", "/api/health");

    private final AuthService auth; private final RateLimiter limiter; private final com.tallyproof.web.AppProps props;
    public Guard(AuthService auth, RateLimiter limiter, com.tallyproof.web.AppProps props) { this.auth = auth; this.limiter = limiter; this.props = props; }

    /** how many proxies of the host add themselves to X-Forwarded-For (checked on Render on 31 Dec 2026: 1) */
    static int proxyHops = Integer.parseInt(System.getenv().getOrDefault("TALLYPROOF_PROXY_HOPS", "1"));

    /**
     * The person's address, used for rate limits. Behind a host, the visitor can write anything into
     * X-Forwarded-For, so we never take its first entry. Render's traffic passes through Cloudflare, which always
     * replaces CF-Connecting-IP with the real address, so that comes first; otherwise we count proxyHops entries
     * back from the end, which only the host's own proxies write.
     */
    public static String clientIp(HttpServletRequest r, boolean behindProxy) {
        if (behindProxy) {
            String cf = r.getHeader("CF-Connecting-IP");
            if (cf != null && !cf.isBlank() && cf.length() < 64) return cf.trim();
            String x = r.getHeader("X-Forwarded-For");
            if (x != null && !x.isBlank()) {
                String[] parts = x.split(",");
                return parts[Math.max(0, parts.length - proxyHops)].trim();
            }
        }
        return r.getRemoteAddr();
    }

    /**
     * Where a page request at the old free address should go: only from a *.onrender.com host, only for GET and HEAD,
     * and only when the base address is a different, https host of our own. Anything else stays where it is.
     */
    static String movedTo(HttpServletRequest req, String baseUrl) {
        if (baseUrl == null || !("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()))) return null;
        String host = req.getHeader("Host");
        if (host == null) return null;
        host = host.toLowerCase(java.util.Locale.ROOT).replaceAll(":\\d+$", "");
        if (!host.endsWith(".onrender.com")) return null;
        java.net.URI b;
        try { b = java.net.URI.create(baseUrl.trim()); } catch (IllegalArgumentException e) { return null; }
        if (!"https".equals(b.getScheme()) || b.getHost() == null) return null;
        String target = b.getHost().toLowerCase(java.util.Locale.ROOT);
        if (target.equals(host) || target.endsWith(".onrender.com") || target.equals("localhost")) return null;
        String path = req.getRequestURI(), query = req.getQueryString();
        if (path == null || !path.startsWith("/") || path.startsWith("//")) path = "/";
        return "https://" + b.getRawAuthority() + path + (query == null ? "" : "?" + query);
    }

    public static String cookie(HttpServletRequest r) {
        if (r.getCookies() == null) return null;
        for (Cookie c : r.getCookies()) if (COOKIE.equals(c.getName())) return c.getValue();
        return null;
    }

    @Override
    public void doFilter(ServletRequest q, ServletResponse s, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) q; HttpServletResponse res = (HttpServletResponse) s;
        res.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()");
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        if (props.secureCookies()) res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        String path = req.getRequestURI();
        // pages and scripts are checked with the server on every load, so a new version never meets an old page
        if (!path.startsWith("/api/")) {
            // once the site has its own domain, pages opened at the old onrender.com address move there, with the same path
            // (proof links and sign-in links already sent keep working; the API is left alone so nothing half-done breaks)
            String to = movedTo(req, props.baseUrl());
            if (to != null) { res.setStatus(301); res.setHeader("Location", to); return; }
            if (!path.startsWith("/fonts/")) res.setHeader("Cache-Control", "no-cache");
            // private pages and proof links stay out of search results
            if (path.startsWith("/p/") || path.startsWith("/lab/") || path.equals("/app.html") || path.equals("/signin.html") || path.equals("/proof.html"))
                res.setHeader("X-Robots-Tag", "noindex, nofollow");
            // /lab holds design previews (the emails as they look in a mail app, 3D ideas); the email previews need their inline styles
            if (path.startsWith("/lab/"))
                res.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
            chain.doFilter(q, s); return;
        }
        res.setHeader("X-Robots-Tag", "noindex");
        res.setHeader("Cache-Control", "no-store");
        if (path.equals("/api/health")) { res.setContentType("application/json"); res.getWriter().write("{\"ok\":true}"); return; }
        String ip = clientIp(req, props.behindProxy());
        req.setAttribute("tp.ip", ip);
        if (!limiter.allow("ip:" + ip, 300, 60_000)) { fail(res, 429, "Too many requests. Please wait a minute."); return; }
        if (!req.getMethod().equals("GET") && !"1".equals(req.getHeader("X-Tallyproof"))) { fail(res, 403, "Missing request header."); return; }
        // JSON bodies are small; only uploads may be large (their size is limited separately)
        String ct = req.getContentType() == null ? "" : req.getContentType().toLowerCase(java.util.Locale.ROOT);
        if (!ct.startsWith("multipart/form-data")) {
            if (req.getContentLengthLong() > MAX_JSON_BYTES) { fail(res, 413, "Request too large."); return; }
            q = new SmallBody(req);
        }
        boolean pub = PUBLIC_API.contains(path) || path.startsWith("/api/proof/");
        UUID user = auth.userFor(cookie(req)).orElse(null);
        if (user != null) req.setAttribute(USER, user);
        if (!pub && user == null) { fail(res, 401, "Please sign in."); return; }
        chain.doFilter(q, s);
    }

    static final int MAX_JSON_BYTES = 64 * 1024;

    /** stops reading a body after MAX_JSON_BYTES, also when the sender doesn't say its size up front */
    static class SmallBody extends HttpServletRequestWrapper {
        SmallBody(HttpServletRequest r) { super(r); }
        @Override public ServletInputStream getInputStream() throws IOException {
            ServletInputStream in = super.getInputStream();
            return new ServletInputStream() {
                long n = 0;
                @Override public int read() throws IOException {
                    int b = in.read();
                    if (b >= 0 && ++n > MAX_JSON_BYTES) throw new IOException("request body too large");
                    return b;
                }
                @Override public int read(byte[] buf, int off, int len) throws IOException {
                    int k = in.read(buf, off, len);
                    if (k > 0 && (n += k) > MAX_JSON_BYTES) throw new IOException("request body too large");
                    return k;
                }
                @Override public boolean isFinished() { return in.isFinished(); }
                @Override public boolean isReady() { return in.isReady(); }
                @Override public void setReadListener(ReadListener l) { in.setReadListener(l); }
            };
        }
        @Override public java.io.BufferedReader getReader() throws IOException {
            return new java.io.BufferedReader(new java.io.InputStreamReader(getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    static void fail(HttpServletResponse res, int code, String msg) throws IOException {
        res.setStatus(code);
        res.setContentType("application/json");
        res.getWriter().write("{\"error\":\"" + msg.replace("\"", "'") + "\"}");
    }
}
