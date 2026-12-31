package com.tallyproof.web.service;

import com.tallyproof.web.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends the sign-in code and the "check is ready" email, each as HTML with a plain-text version. With no mail server set (spring.mail.host), the link is written to the
 * app's console instead, which is fine for running on your own laptop.
 */
@Component
public class Mailer {
    private static final Logger log = LoggerFactory.getLogger(Mailer.class);
    private final ObjectProvider<JavaMailSender> sender;
    private final AppProps props;
    private final org.springframework.core.env.Environment env;

    public Mailer(ObjectProvider<JavaMailSender> sender, AppProps props, org.springframework.core.env.Environment env) {
        this.sender = sender; this.props = props; this.env = env;
    }

    public void sendSignInLink(String to, String link, String code) {
        String spaced = code.substring(0, 3) + " " + code.substring(3);
        String text = "Your Tickfig sign-in code is " + spaced + "\n\nType it on the page where you asked for it, or open this link to sign in:\n" + link
                + "\n\nThe code and the link work once and end in 15 minutes.\nIf you didn't ask to sign in, you can ignore this email. Nobody can sign in without the code.";
        String html = EmailLayout.page("Your Tickfig sign-in code", spaced + " is your sign-in code. It ends in 15 minutes.",
                EmailLayout.heading("Your sign-in code")
                        + EmailLayout.para("Type this code on the page where you asked for it.")
                        + EmailLayout.code(spaced)
                        + EmailLayout.para("It works once and ends in 15 minutes. Or sign in with one press:")
                        + EmailLayout.button(link, "Sign in to Tickfig", EmailLayout.INK),
                "If you didn't ask to sign in, you can ignore this email. Nobody can sign in without the code.", base());
        send(to, "Your Tickfig sign-in code: " + spaced, text, html,
                "SIGN-IN LINK for " + to + " (no mail server set, so it is shown here):\n  " + link + "\n  SIGN-IN CODE for " + to + ": " + code);
    }

    /**
     * Tells the owner a check has finished. It holds only the file's name, the counts and a link to the
     * signed-in app, never the report's sentences or numbers, so a forwarded email gives nothing away.
     */
    public void sendCheckReady(String to, String reportName, boolean ok, int matched, int wrong, int notChecked, String link) {
        String subject = ok ? "Your Tickfig check is ready: " + matched + " match, " + wrong + " wrong"
                            : "Your Tickfig check couldn't run";
        String body = ok
                ? "The check of " + reportName + " has finished.\n\n" + matched + " figures match the spreadsheets, " + wrong
                  + " are wrong and " + notChecked + " couldn't be checked.\n\nSee every figure (you'll need to be signed in):\n" + link
                : "The check of " + reportName + " couldn't run, and it doesn't count toward your free checks.\n\nSee why (you'll need to be signed in):\n" + link;
        body += "\n\nYou asked for this email when you sent the check. Each check sends at most one.";
        String name = "<b style=\"color:" + EmailLayout.INK + "\">" + EmailLayout.esc(reportName) + "</b>";
        String html = ok
                ? EmailLayout.page(subject, matched + " match, " + wrong + " wrong, " + notChecked + " couldn't be checked.",
                    EmailLayout.heading(wrong > 0 ? "Your check found " + wrong + (wrong == 1 ? " wrong figure" : " wrong figures") : "Your check is ready")
                        + EmailLayout.para("The check of " + name + " has finished.")
                        + EmailLayout.stats(matched, wrong, notChecked)
                        + EmailLayout.button(link, wrong > 0 ? "See the wrong figures" : "See every figure", wrong > 0 ? EmailLayout.PENCIL : EmailLayout.INK),
                    "You asked for this email when you sent the check, and each check sends at most one. The link needs you to be signed in.", base())
                : EmailLayout.page(subject, "It doesn't count toward your free checks.",
                    EmailLayout.heading("Your check couldn't run")
                        + EmailLayout.para("The check of " + name + " couldn't run. It doesn't count toward your free checks.")
                        + EmailLayout.button(link, "See why", EmailLayout.INK),
                    "You asked for this email when you sent the check, and each check sends at most one. The link needs you to be signed in.", base());
        send(to, subject, body, html, "CHECK READY EMAIL for " + to + ": " + subject + "\n  " + link);
    }

    private String base() { return props.baseUrl() == null ? "" : props.baseUrl().trim(); }

    private void send(String to, String subject, String text, String html, String consoleLine) {
        if (props.brevoKey() != null && !props.brevoKey().isBlank()) { sendBrevo(to, subject, text, html); return; }
        String host = env.getProperty("spring.mail.host");
        JavaMailSender s = sender.getIfAvailable();
        if (host == null || host.isBlank() || s == null) {
            log.info("\n\n  {}\n", consoleLine);
            return;
        }
        try {
            var m = s.createMimeMessage();
            var h = new org.springframework.mail.javamail.MimeMessageHelper(m, true, "UTF-8");
            h.setFrom(props.mailFrom(), fromName());
            h.setTo(to);
            h.setSubject(subject);
            h.setText(text, html);
            s.send(m);
        } catch (jakarta.mail.MessagingException | java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException("We couldn't send the email. Please try again in a minute.");
        }
    }

    /** Brevo's email API over HTTPS (https://developers.brevo.com/docs/send-a-transactional-email) */
    private String fromName() { return props.mailFromName() == null || props.mailFromName().isBlank() ? "Tickfig" : props.mailFromName(); }

    private void sendBrevo(String to, String subject, String text, String html) {
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var body = json.createObjectNode();
            body.putObject("sender").put("email", props.mailFrom()).put("name", fromName());
            body.putArray("to").addObject().put("email", to);
            body.put("subject", subject);
            body.put("textContent", text);
            body.put("htmlContent", html);
            var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("api-key", props.brevoKey().trim()).header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var res = java.net.http.HttpClient.newHttpClient().send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new IllegalStateException("Brevo answered " + res.statusCode());
        } catch (Exception e) {
            log.warn("could not send an email: {}", e.getMessage());
            throw new IllegalStateException("We couldn't send the email. Please try again in a minute.");
        }
    }
}
