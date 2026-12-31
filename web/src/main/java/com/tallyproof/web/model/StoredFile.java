package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** One uploaded file, encrypted, kept in the database for 24 hours (free hosts have no lasting disk). */
@Entity @Table(name = "stored_files", indexes = {@Index(columnList = "checkId"), @Index(columnList = "createdAt")})
public class StoredFile {
    @Id public UUID id = UUID.randomUUID();
    @Column(nullable = false) public UUID checkId;
    @Column(nullable = false, length = 200) public String path;   // "report.pdf" or "s0/sales.xlsx"
    @Column(length = 15_000_000) public byte[] sealed;
    public Instant createdAt = Instant.now();
}
