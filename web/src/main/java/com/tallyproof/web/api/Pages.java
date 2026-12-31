package com.tallyproof.web.api;

import com.tallyproof.web.AppProps;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The pages search engines see: the home page and the sample with this site's own address, robots.txt and sitemap.xml. */
@Controller
public class Pages {
    private final AppProps props;
    private final Map<String, String> files = new ConcurrentHashMap<>();
    public Pages(AppProps props) { this.props = props; }

    /** proof pages: the token stays in the address and proof.html reads it */
    @GetMapping("/p/{token}")
    public String proof() { return "forward:/proof.html"; }

    String base() {
        String b = props.baseUrl() == null ? "" : props.baseUrl().trim();
        return b.replaceAll("/+$", "");
    }

    private String file(String name) {
        return files.computeIfAbsent(name, n -> {
            try { return new String(new ClassPathResource("static/" + n).getInputStream().readAllBytes(), StandardCharsets.UTF_8); }
            catch (IOException e) { throw new IllegalStateException("missing page " + n, e); }
        });
    }

    private ResponseEntity<String> html(String body) {
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8)).body(body);
    }

    /** the base address goes into the canonical link, the share card and the structured data */
    @GetMapping({"/", "/index.html"})
    @ResponseBody
    public ResponseEntity<String> home() { return html(file("index.html").replace("__BASE__", attr(base()))); }

    /** the sample check at its own address, so it can be found in search */
    @GetMapping("/sample")
    @ResponseBody
    public ResponseEntity<String> sample() {
        String page = file("app.html")
                .replace("<meta name=\"robots\" content=\"noindex\">", "<meta name=\"robots\" content=\"index, follow\">")
                .replace("<title>My checks | Tickfig</title>",
                        "<title>Sample check: every figure in a report traced to its spreadsheet | Tickfig</title>\n"
                                + "<meta name=\"description\" content=\"See a finished Tickfig check of a made-up sales report: which figures match the spreadsheet, which are wrong, by how much, and the fix for each.\">\n"
                                + "<link rel=\"canonical\" href=\"" + attr(base()) + "/sample\">\n"
                                + "<meta property=\"og:type\" content=\"website\">\n<meta property=\"og:site_name\" content=\"Tickfig\">\n"
                                + "<meta property=\"og:title\" content=\"A sample Tickfig check: every figure traced to its spreadsheet\">\n"
                                + "<meta property=\"og:description\" content=\"Which figures match the spreadsheet, which are wrong, by how much, and the fix for each.\">\n"
                                + "<meta property=\"og:url\" content=\"" + attr(base()) + "/sample\">\n"
                                + "<meta property=\"og:image\" content=\"" + attr(base()) + "/brand/og.png\">\n"
                                + "<meta property=\"og:image:alt\" content=\"Tickfig: a report figure marked wrong, with what the spreadsheet says\">\n"
                                + "<meta name=\"twitter:card\" content=\"summary_large_image\">");
        return html(page);
    }

    @GetMapping(value = "/robots.txt", produces = "text/plain;charset=UTF-8")
    @ResponseBody
    public String robots() {
        return "User-agent: *\nAllow: /\nAllow: /sample\nDisallow: /api/\nDisallow: /app.html\nDisallow: /signin.html\nDisallow: /p/\nDisallow: /lab/\n\nSitemap: " + base() + "/sitemap.xml\n";
    }

    @GetMapping(value = "/sitemap.xml", produces = "application/xml;charset=UTF-8")
    @ResponseBody
    public String sitemap() {
        String day = LocalDate.now().toString(), b = xml(base());
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n"
                + "  <url><loc>" + b + "/</loc><lastmod>" + day + "</lastmod><priority>1.0</priority></url>\n"
                + "  <url><loc>" + b + "/sample</loc><lastmod>" + day + "</lastmod><priority>0.8</priority></url>\n"
                + "</urlset>\n";
    }

    static String attr(String s) { return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }
    static String xml(String s) { return attr(s).replace("'", "&apos;"); }
}
