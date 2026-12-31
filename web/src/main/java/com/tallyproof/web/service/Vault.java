package com.tallyproof.web.service;

import com.tallyproof.web.AppProps;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.SecureRandom;

/** Encrypts uploaded files at rest (AES-256-GCM). The key lives in the data folder, never in the database. */
@Component
public class Vault {
    private final AppProps props;
    private SecretKey key;
    private final SecureRandom rnd = new SecureRandom();

    public Vault(AppProps props) { this.props = props; }

    @PostConstruct
    void load() throws Exception {
        if (hostMode()) {
            String raw = props.filesKey().trim();
            byte[] k = null;
            try { k = java.util.Base64.getDecoder().decode(raw); } catch (IllegalArgumentException e) {
                try { k = java.util.Base64.getUrlDecoder().decode(raw); } catch (IllegalArgumentException ignored) { }
            }
            // a host's generated secret may come in another shape: then use its SHA-256, which is 32 bytes
            if (k == null || k.length != 32) k = java.security.MessageDigest.getInstance("SHA-256").digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            key = new SecretKeySpec(k, "AES");
            return;
        }
        Path f = Path.of(props.dataDir()).resolve("keys").resolve("files.key");
        Files.createDirectories(f.getParent());
        if (Files.exists(f)) key = new SecretKeySpec(Files.readAllBytes(f), "AES");
        else {
            KeyGenerator g = KeyGenerator.getInstance("AES"); g.init(256);
            key = g.generateKey();
            Files.write(f, key.getEncoded(), StandardOpenOption.CREATE_NEW);
        }
    }

    /** on a host the files key comes from its secret settings; on a laptop it lives in the data folder */
    public boolean hostMode() { return props.filesKey() != null && !props.filesKey().isBlank(); }

    public byte[] seal(byte[] plain) throws Exception {
        byte[] iv = new byte[12]; rnd.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain);
        return ByteBuffer.allocate(12 + ct.length).put(iv).put(ct).array();
    }

    public byte[] open(byte[] sealed) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, sealed, 0, 12));
        return c.doFinal(sealed, 12, sealed.length - 12);
    }
}
