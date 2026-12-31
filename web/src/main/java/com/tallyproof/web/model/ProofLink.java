package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A public proof page. The record is frozen and signed when the link is made. */
@Entity @Table(name = "proof_links")
public class ProofLink {
    @Id public String token;
    @Column(nullable = false) public UUID checkId;
    @Column(nullable = false) public UUID userId;
    public boolean showNumbers;
    public boolean active = true;
    public Instant createdAt = Instant.now();
    public Instant expiresAt;
    @Column(length = 8_000_000) public String record;   // canonical JSON, exactly what was signed
    @Column(length = 200) public String signature;                // Ed25519, base64
}
