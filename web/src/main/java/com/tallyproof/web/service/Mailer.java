package com.tallyproof.web.service;

import com.tallyproof.web.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends sign-in links. With no mail server set (spring.mail.host), the link is written to the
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
        String text = "Your Tallyproof sign-in code is " + spaced + "\n\nType it on the page where you asked for it, or open this link instead:\n" + link
                + "\n\nThe code and the link work once and end in 15 minutes. If you didn't ask for them, you can ignore this email.";
        send(to, "Your Tallyproof sign-in code: " + spaced, text,
                "SIGN-IN LINK for " + to + " (no mail server set, so it is shown here):\n  " + link + "\n  SIGN-IN CODE for " + to + ": " + code);
    }

    /**
     * Tells the owner a check has finished. It holds only the file's name, the counts and a link to the
     * signed-in app, never the report's sentences or numbers, so a forwarded email gives nothing away.
     */
    public void sendCheckReady(String to, String reportName, boolean ok, int matched, int wrong, int notChecked, String link) {
        String subject = ok ? "Your Tallyproof check is ready: " + matched + " match, " + wrong + " wrong"
                            : "Your Tallyproof check couldn't run";
        String body = ok
                ? "The check of " + reportName + " has finished.\n\n" + matched + " figures match the spreadsheets, " + wrong
                  + " are wrong and " + notChecked + " couldn't be checked.\n\nSee every figure (you'll need to be signed in):\n" + link
                : "The check of " + reportName + " couldn't run, and it doesn't count toward your free checks.\n\nSee why (you'll need to be signed in):\n" + link;
        body += "\n\nYou asked for this email when you sent the check. Each check sends at most one.";
        send(to, subject, body, "CHECK READY EMAIL for " + to + ": " + subject + "\n  " + link);
    }

    private void send(String to, String subject, String text, String consoleLine) {
        if (props.brevoKey() != null && !props.brevoKey().isBlank()) { sendBrevo(to, subject, text); return; }
        String host = env.getProperty("spring.mail.host");
        JavaMailSender s = sender.getIfAvailable();
        if (host == null || host.isBlank() || s == null) {
            log.info("\n\n  {}\n", consoleLine);
            return;
        }
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(props.mailFrom());
        m.setTo(to);
        m.setSubject(subject);
        m.setText(text);
        s.send(m);
    }

    /** Brevo's email API over HTTPS (https://developers.brevo.com/docs/send-a-transactional-email) */
    private void sendBrevo(String to, String subject, String text) {
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var body = json.createObjectNode();
            body.putObject("sender").put("email", props.mailFrom()).put("name", props.mailFromName() == null || props.mailFromName().isBlank() ? "Tallyproof" : props.mailFromName());
            body.putArray("to").addObject().put("email", to);
            body.put("subject", subject);
            body.put("textContent", text);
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
