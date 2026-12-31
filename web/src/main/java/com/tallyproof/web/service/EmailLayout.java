package com.tallyproof.web.service;

/**
 * The HTML for Tickfig's emails. Built for mail apps, not browsers: one centred table, inline styles only, no
 * scripts, no web fonts, no background images, so Gmail, Outlook and phone mail apps draw it the same. Colours
 * keep enough contrast when a mail app turns the email dark by itself, and the light/dark meta tags let the apps
 * that support it pick the darker set. Every value that comes from a user is escaped.
 */
final class EmailLayout {
    private EmailLayout() {}

    static final String INK = "#0B1F3A", SLATE = "#4A5B72", QUIET = "#7B8A9E", RULE = "#D9E1E9", MIST = "#F4F7FA",
            TICK = "#0E9F6E", TICK_WASH = "#E4F5EE", PENCIL = "#D92D3A", PENCIL_WASH = "#FBE9EA", UNSURE_WASH = "#EEF1F5", BLUE = "#2B6CFF";
    private static final String FONT = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";
    private static final String MONO = "ui-monospace,SFMono-Regular,Menlo,Consolas,'Courier New',monospace";

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> b.append("&amp;"); case '<' -> b.append("&lt;"); case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;"); case '\'' -> b.append("&#39;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    /** a bulletproof button: a table cell with the colour, so Outlook draws it too */
    static String button(String href, String label, String colour) {
        return "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:28px 0 8px\"><tr>"
                + "<td align=\"center\" bgcolor=\"" + colour + "\" style=\"border-radius:10px;background:" + colour + "\">"
                + "<a href=\"" + esc(href) + "\" target=\"_blank\" style=\"display:inline-block;padding:14px 26px;font:600 16px/1 " + FONT
                + ";color:#FFFFFF;text-decoration:none;border-radius:10px\">" + esc(label) + "</a></td></tr></table>";
    }

    static String heading(String text) {
        return "<h1 style=\"margin:0 0 12px;font:700 24px/1.3 " + FONT + ";color:" + INK + ";letter-spacing:-0.01em\">" + text + "</h1>";
    }

    static String para(String html) {
        return "<p style=\"margin:0 0 14px;font:400 16px/1.55 " + FONT + ";color:" + SLATE + "\">" + html + "</p>";
    }

    static String code(String spaced) {
        return "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:20px 0 18px\"><tr>"
                + "<td bgcolor=\"" + MIST + "\" style=\"background:" + MIST + ";border:1px solid " + RULE + ";border-radius:12px;padding:16px 26px\">"
                + "<span style=\"font:700 34px/1 " + MONO + ";letter-spacing:0.18em;color:" + INK + "\">" + esc(spaced) + "</span>"
                + "</td></tr></table>";
    }

    /** one figure count with its label, used three in a row for a finished check */
    static String stat(int n, String label, String colour, String wash) {
        return "<td width=\"33%\" valign=\"top\" style=\"padding:0 4px\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>"
                + "<td bgcolor=\"" + wash + "\" style=\"background:" + wash + ";border-radius:12px;padding:14px 12px\">"
                + "<div style=\"font:700 28px/1 " + FONT + ";color:" + colour + "\">" + n + "</div>"
                + "<div style=\"margin-top:6px;font:500 13px/1.3 " + FONT + ";color:" + SLATE + "\">" + esc(label) + "</div>"
                + "</td></tr></table></td>";
    }

    static String stats(int matched, int wrong, int notChecked) {
        return "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:18px 0 4px\"><tr>"
                + stat(matched, matched == 1 ? "figure matches" : "figures match", TICK, TICK_WASH)
                + stat(wrong, wrong == 1 ? "figure is wrong" : "figures are wrong", PENCIL, PENCIL_WASH)
                + stat(notChecked, "couldn't be checked", SLATE, UNSURE_WASH)
                + "</tr></table>";
    }

    /**
     * The whole email around a body. preheader is the line mail apps show after the subject in the inbox list.
     * base is the site's address, used for the logo picture and the footer link (left out when it isn't https).
     */
    static String page(String title, String preheader, String body, String footer, String base) {
        boolean web = base != null && base.startsWith("https://");
        String host = web ? base.replaceFirst("^https://", "").replaceAll("/+$", "") : "";
        String logo = web
                ? "<img src=\"" + esc(base.replaceAll("/+$", "")) + "/brand/icon-180.png\" width=\"36\" height=\"36\" alt=\"\" style=\"display:block;border:0;border-radius:9px\">"
                : "";
        return "<!doctype html><html lang=\"en\" xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"color-scheme\" content=\"light dark\"><meta name=\"supported-color-schemes\" content=\"light dark\">"
                + "<title>" + esc(title) + "</title>"
                + "<style>:root{color-scheme:light dark;supported-color-schemes:light dark}"
                + "@media (prefers-color-scheme:dark){.tf-bg{background:#0A1422!important}.tf-card{background:#0F1C2E!important;border-color:#22344B!important}"
                + ".tf-card h1,.tf-ink{color:#EAF0F7!important}.tf-card p,.tf-card div{color:#A3B3C7!important}.tf-card span{color:#EAF0F7!important}"
                + ".tf-card td[bgcolor]{background:#1A2A40!important;border-color:#22344B!important}}"
                + "@media (max-width:520px){.tf-pad{padding:28px 22px!important}}</style></head>"
                + "<body class=\"tf-bg\" style=\"margin:0;padding:0;background:" + MIST + "\">"
                + "<div style=\"display:none;max-height:0;overflow:hidden;opacity:0;color:transparent\">" + esc(preheader)
                + "&#8199;&#847;&#8199;&#847;&#8199;&#847;&#8199;&#847;&#8199;&#847;&#8199;&#847;&#8199;&#847;&#8199;&#847;</div>"
                + "<table role=\"presentation\" class=\"tf-bg\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" bgcolor=\"" + MIST + "\" style=\"background:" + MIST + "\">"
                + "<tr><td align=\"center\" style=\"padding:32px 12px\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"max-width:540px\">"
                + "<tr><td style=\"padding:0 4px 18px\"><table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>"
                + (logo.isEmpty() ? "" : "<td style=\"padding-right:10px\">" + logo + "</td>")
                + "<td class=\"tf-ink\" style=\"font:700 19px/1 " + FONT + ";color:" + INK + ";letter-spacing:-0.01em\">Tickfig</td></tr></table></td></tr>"
                + "<tr><td class=\"tf-card tf-pad\" bgcolor=\"#FFFFFF\" style=\"background:#FFFFFF;border:1px solid " + RULE + ";border-radius:16px;padding:36px 34px\">"
                + body + "</td></tr>"
                + "<tr><td style=\"padding:18px 6px 0;font:400 13px/1.55 " + FONT + ";color:" + QUIET + "\">" + footer
                + (web ? "<br><a href=\"" + esc(base) + "\" style=\"color:" + QUIET + ";text-decoration:underline\">" + esc(host) + "</a>" : "")
                + "</td></tr></table></td></tr></table></body></html>";
    }
}
