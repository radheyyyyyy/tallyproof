package com.tallyproof.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
@EnableJpaRepositories(considerNestedRepositories = true)
public class TallyproofApp {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--keygen")) { keygen(); return; }
        databaseUrlFromHost();
        baseUrlFromHost();
        SpringApplication.run(TallyproofApp.class, args);
    }

    /** prints fresh keys to paste into the host's secret settings */
    static void keygen() throws Exception {
        var kp = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var g = javax.crypto.KeyGenerator.getInstance("AES"); g.init(256);
        var b64 = java.util.Base64.getEncoder();
        System.out.println("TALLYPROOF_SIGNING_KEY=" + b64.encodeToString(kp.getPrivate().getEncoded()));
        System.out.println("TALLYPROOF_SIGNING_PUBLIC_KEY=" + b64.encodeToString(kp.getPublic().getEncoded()));
        System.out.println("TALLYPROOF_FILES_KEY=" + b64.encodeToString(g.generateKey().getEncoded()));
        System.out.println("# Keep these secret and never change them: old proof links and kept files depend on them.");
    }

    /**
     * Render gives every service its own public address (RENDER_EXTERNAL_URL), which can differ from the name
     * asked for (e.g. tallyproof-f3kk.onrender.com). Use it unless a custom domain is set as the base address.
     */
    static void baseUrlFromHost() {
        String render = System.getenv("RENDER_EXTERNAL_URL"), set = System.getenv("TALLYPROOF_BASE_URL");
        if (render == null || !render.startsWith("https://")) return;
        if (set == null || set.isBlank() || set.contains(".onrender.com")) System.setProperty("tallyproof.base-url", render);
    }

    /**
     * Hosts like Neon give a database address as postgresql://user:password@host/db?sslmode=require.
     * Java needs it split into a jdbc: address, a user name and a password.
     */
    static void databaseUrlFromHost() {
        String u = System.getenv("DATABASE_URL");
        if (u == null || !(u.startsWith("postgres://") || u.startsWith("postgresql://"))) return;
        java.net.URI uri = java.net.URI.create(u.replaceFirst("^postgres(ql)?://", "http://"));
        String[] cred = uri.getRawUserInfo() == null ? new String[0] : uri.getRawUserInfo().split(":", 2);
        String jdbc = "jdbc:postgresql://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + uri.getRawPath()
                + (uri.getRawQuery() == null ? "?sslmode=require" : "?" + uri.getRawQuery());
        System.setProperty("spring.datasource.url", jdbc);
        if (cred.length > 0) System.setProperty("spring.datasource.username", java.net.URLDecoder.decode(cred[0], java.nio.charset.StandardCharsets.UTF_8));
        if (cred.length > 1) System.setProperty("spring.datasource.password", java.net.URLDecoder.decode(cred[1], java.nio.charset.StandardCharsets.UTF_8));
    }
}
