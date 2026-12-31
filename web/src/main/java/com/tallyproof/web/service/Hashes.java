package com.tallyproof.web.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

public final class Hashes {
    private static final SecureRandom RND = new SecureRandom();
    private Hashes() { }
    /** an unguessable token: 32 random bytes, URL-safe */
    public static String token() {
        byte[] b = new byte[32]; RND.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
    public static String sha256(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    public static String sha256(String s) { return sha256(s.getBytes(StandardCharsets.UTF_8)); }
}
