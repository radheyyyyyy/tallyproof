package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** One check of a report against its sheets. Files are deleted once it has run; only results stay. */
@Entity @Table(name = "checks", indexes = @Index(columnList = "userId,createdAt"))
public class CheckJob {
    public enum Status { QUEUED, RUNNING, DONE, FAILED }
    @Id public UUID id = UUID.randomUUID();
    @Column(nullable = false) public UUID userId;
    @Enumerated(EnumType.STRING) public Status status = Status.QUEUED;
    public String reportName;
    public String reportSha256;
    @Column(length = 8_000_000) public String sheetsJson;   // [{name, sha256}]
    public Instant createdAt = Instant.now();
    public Instant finishedAt;
    public String writer;
    public String error;
    public int matched, wrong, notChecked;
    @Column(length = 8_000_000) public String resultsJson;
}
