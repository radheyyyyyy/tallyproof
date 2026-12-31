package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A signed-in browser. Only a hash of the cookie value is stored. */
@Entity @Table(name = "sessions")
public class WebSession {
    @Id public String idHash;
    @Column(nullable = false) public UUID userId;
    public Instant expiresAt;
}
