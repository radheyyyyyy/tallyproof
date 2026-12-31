package com.tallyproof.web.service;

import com.tallyproof.web.AppProps;
import com.tallyproof.web.model.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Sign-in by emailed link. No passwords are kept. */
@Service
public class AuthService {
    public static final Duration LINK_LIFE = Duration.ofMinutes(15), SESSION_LIFE = Duration.ofDays(30);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,255}\\.[^@\\s]{2,}$");

    private final Repos.Users users; private final Repos.Tokens tokens; private final Repos.Sessions sessions;
    private final Mailer mailer; private final AppProps props;

    public AuthService(Repos.Users users, Repos.Tokens tokens, Repos.Sessions sessions, Mailer mailer, AppProps props) {
        this.users = users; this.tokens = tokens; this.sessions = sessions; this.mailer = mailer; this.props = props;
    }

    public static String cleanEmail(String e) {
        if (e == null) return null;
        String x = e.trim().toLowerCase(Locale.ROOT);
        return EMAIL.matcher(x).matches() ? x : null;
    }

    /** at most this many sign-in emails a day in all, so nobody can use up the free email allowance (300 a day) */
    public static final int MAX_EMAILS_PER_DAY = 250;

    @Transactional
    public void requestLink(String email) {
        // a link expires 15 minutes after it is made and is deleted a day after that, so this counts the last 24 hours
        if (tokens.countExpiringAfter(Instant.now().minus(Duration.ofDays(1)).plus(LINK_LIFE)) >= MAX_EMAILS_PER_DAY)
            throw new IllegalStateException("Too many people are signing in today. Please try again tomorrow.");
        String t = Hashes.token();
        LoginToken lt = new LoginToken();
        lt.tokenHash = Hashes.sha256(t);
        lt.email = email;
        lt.expiresAt = Instant.now().plus(LINK_LIFE);
        tokens.save(lt);
        mailer.sendSignInLink(email, props.baseUrl().replaceAll("/$", "") + "/signin.html#" + t);
    }

    /** uses up the link and returns a new session cookie value, or empty if the link is bad, used or expired */
    @Transactional
    public Optional<String> useLink(String token) {
        if (token == null || token.length() > 100) return Optional.empty();
        String h = Hashes.sha256(token);
        if (tokens.claim(h, Instant.now()) != 1) return Optional.empty();
        LoginToken lt = tokens.findById(h).orElseThrow();
        UserAccount u = users.findByEmail(lt.email).orElseGet(() -> { UserAccount n = new UserAccount(); n.email = lt.email; return users.save(n); });
        String sid = Hashes.token();
        WebSession s = new WebSession();
        s.idHash = Hashes.sha256(sid);
        s.userId = u.id;
        s.expiresAt = Instant.now().plus(SESSION_LIFE);
        sessions.save(s);
        return Optional.of(sid);
    }

    public Optional<UUID> userFor(String sessionId) {
        if (sessionId == null || sessionId.length() > 100) return Optional.empty();
        return sessions.findById(Hashes.sha256(sessionId)).filter(s -> s.expiresAt.isAfter(Instant.now())).map(s -> s.userId);
    }

    @Transactional
    public void signOut(String sessionId) { if (sessionId != null) sessions.deleteById(Hashes.sha256(sessionId)); }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    public void cleanUp() {
        tokens.deleteByExpiresAtBefore(Instant.now().minus(Duration.ofDays(1)));
        sessions.deleteByExpiresAtBefore(Instant.now());
    }
}
