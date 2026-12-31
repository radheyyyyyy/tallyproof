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

    public void sendSignInLink(String to, String link) {
        String text = "Open this link to sign in to Tallyproof. It works once and expires in 15 minutes.\n\n" + link
                + "\n\nIf you didn't ask for it, you can ignore this email.";
        if (props.brevoKey() != null && !props.brevoKey().isBlank()) { sendBrevo(to, text); return; }
        String host = env.getProperty("spring.mail.host");
        JavaMailSender s = sender.getIfAvailable();
        if (host == null || host.isBlank() || s == null) {
            log.info("\n\n  SIGN-IN LINK for {} (no mail server set, so it is shown here):\n  {}\n", to, link);
            return;
        }
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(props.mailFrom());
        m.setTo(to);
        m.setSubject("Your Tallyproof sign-in link");
        m.setText(text);
        s.send(m);
    }

    /** Brevo's email API over HTTPS (https://developers.brevo.com/docs/send-a-transactional-email) */
    private void sendBrevo(String to, String text) {
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var body = json.createObjectNode();
            body.putObject("sender").put("email", props.mailFrom()).put("name", props.mailFromName() == null || props.mailFromName().isBlank() ? "Tallyproof" : props.mailFromName());
            body.putArray("to").addObject().put("email", to);
            body.put("subject", "Your Tallyproof sign-in link");
            body.put("textContent", text);
            var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("api-key", props.brevoKey().trim()).header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var res = java.net.http.HttpClient.newHttpClient().send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new IllegalStateException("Brevo answered " + res.statusCode());
        } catch (Exception e) {
            log.warn("could not send the sign-in email: {}", e.getMessage());
            throw new IllegalStateException("We couldn't send the sign-in email. Please try again in a minute.");
        }
    }
}
