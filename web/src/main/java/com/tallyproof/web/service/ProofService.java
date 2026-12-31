package com.tallyproof.web.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tallyproof.web.AppProps;
import com.tallyproof.web.model.*;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Proof links. When a link is made, the check's results are frozen into a record (numbers shown or
 * hidden), and the record is signed with the server's Ed25519 key. Anyone can check the signature with
 * the public key, so a faked or edited proof page can be spotted.
 */
@Service
public class ProofService {
    private final Repos.Proofs proofs; private final AppProps props; private final Vault vault; private final Repos.Keys keyRepo;
    private final ObjectMapper json = new ObjectMapper();
    private PrivateKey priv; private PublicKey pub;

    public ProofService(Repos.Proofs proofs, AppProps props, Vault vault, Repos.Keys keyRepo) {
        this.proofs = proofs; this.props = props; this.vault = vault; this.keyRepo = keyRepo;
    }

    @PostConstruct
    void keys() throws Exception {
        KeyFactory kf0 = KeyFactory.getInstance("Ed25519");
        if (props.signingKey() != null && !props.signingKey().isBlank()) {
            priv = kf0.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(props.signingKey().trim())));
            pub = kf0.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(props.signingPublicKey().trim())));
            // make sure the two keys belong together, or every proof would fail to verify
            Signature s = Signature.getInstance("Ed25519"); s.initSign(priv); s.update(new byte[]{1}); byte[] sig = s.sign();
            Signature v = Signature.getInstance("Ed25519"); v.initVerify(pub); v.update(new byte[]{1});
            if (!v.verify(sig)) throw new IllegalStateException("TALLYPROOF_SIGNING_KEY and TALLYPROOF_SIGNING_PUBLIC_KEY don't match");
            return;
        }
        if (vault.hostMode()) {
            // on a host with no lasting disk: make the key pair once, keep it in the database, private part encrypted
            KeyFactory kf = KeyFactory.getInstance("Ed25519");
            AppKey k = keyRepo.findById("proof-signing").orElse(null);
            if (k == null) {
                KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
                k = new AppKey();
                k.name = "proof-signing";
                k.publicKey = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
                k.sealedPrivate = Base64.getEncoder().encodeToString(vault.seal(kp.getPrivate().getEncoded()));
                keyRepo.save(k);
            }
            pub = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(k.publicKey)));
            priv = kf.generatePrivate(new PKCS8EncodedKeySpec(vault.open(Base64.getDecoder().decode(k.sealedPrivate))));
            return;
        }
        Path dir = Path.of(props.dataDir()).resolve("keys");
        Files.createDirectories(dir);
        Path pf = dir.resolve("proof-signing.key"), uf = dir.resolve("proof-signing.pub");
        KeyFactory kf = KeyFactory.getInstance("Ed25519");
        if (Files.exists(pf)) {
            priv = kf.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(pf)));
            pub = kf.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(uf)));
        } else {
            KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            priv = kp.getPrivate(); pub = kp.getPublic();
            Files.write(pf, priv.getEncoded(), StandardOpenOption.CREATE_NEW);
            Files.write(uf, pub.getEncoded(), StandardOpenOption.CREATE_NEW);
        }
    }

    public String publicKeyBase64() { return Base64.getEncoder().encodeToString(pub.getEncoded()); }

    public ProofLink create(CheckJob j, JsonNode results, boolean showNumbers) throws Exception {
        ProofLink p = new ProofLink();
        p.token = Hashes.token();
        p.checkId = j.id; p.userId = j.userId;
        p.showNumbers = showNumbers;
        p.expiresAt = Instant.now().plus(Duration.ofDays(props.proofDays()));
        p.record = record(j, results, showNumbers, p.createdAt, p.expiresAt);
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(priv);
        s.update(p.record.getBytes(StandardCharsets.UTF_8));
        p.signature = Base64.getEncoder().encodeToString(s.sign());
        return proofs.save(p);
    }

    public boolean verify(String record, String signatureB64) {
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(pub);
            s.update(record.getBytes(StandardCharsets.UTF_8));
            return s.verify(Base64.getDecoder().decode(signatureB64));
        } catch (Exception e) { return false; }
    }

    private static String mask(String s) { return s == null ? null : s.replaceAll("\\d", "•"); }

    /** the canonical record: fixed field order, compact JSON, exactly what gets signed */
    String record(CheckJob j, JsonNode results, boolean show, Instant created, Instant expires) throws Exception {
        ObjectNode r = json.createObjectNode();
        r.put("kind", "tallyproof-proof").put("version", 1);
        r.put("check", j.id.toString());
        r.put("checkedAt", String.valueOf(j.finishedAt));
        r.put("linkMade", created.toString()).put("expires", expires.toString());
        r.put("numbersShown", show);
        r.put("report", j.reportName).put("reportSha256", j.reportSha256);
        r.set("sheets", json.readTree(j.sheetsJson));
        r.put("engine", "tallyproof-engine 0.1.0").put("recipesBy", j.writer);
        int m = 0, w = 0, n = 0;
        ArrayNode figs = r.putArray("figures");
        for (JsonNode x : results) {
            String v = x.get("verdict").asText();
            switch (v) { case "MATCHED" -> m++; case "WRONG" -> w++; default -> n++; }
            ObjectNode f = figs.addObject();
            f.put("sentence", show ? x.path("sentenceText").asText() : mask(x.path("sentenceText").asText()));
            f.put("figure", show ? x.path("figure").asText() : mask(x.path("figure").asText()));
            f.put("verdict", v);
            if (show && x.has("sourceValue")) f.put("sourceValue", x.get("sourceValue").asText());
            if (x.has("recipeWords")) f.put("howChecked", x.get("recipeWords").asText());
            if (show && x.has("note")) f.put("note", x.get("note").asText());
            if (!show && x.has("note") && v.equals("NOT_CHECKED")) f.put("note", mask(x.get("note").asText()));
            if (x.path("fixed").asBoolean(false)) f.put("recipeFixedByOwner", true);
        }
        ObjectNode c = r.putObject("counts");
        c.put("matched", m).put("wrong", w).put("notChecked", n).put("total", m + w + n);
        return json.writeValueAsString(r);
    }

    public Optional<ProofLink> live(String token) {
        if (token == null || token.length() > 100) return Optional.empty();
        return proofs.findById(token).filter(p -> p.active && p.expiresAt.isAfter(Instant.now()));
    }
}
