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
    // progress, for the live wait time (nullable so older rows still load)
    public String stage;            // read, find, check
    public Instant startedAt, stageStartedAt;
    @Column(name = "notify_when_ready") public Boolean notify;   // email the owner when the check is ready
    public Instant notifiedAt;
    // batch 2
    public String strictness;       // exact (default), half (within 0.5%), two (within 2%)
    public UUID previousId;         // the earlier version this report replaces
    @Column(length = 2_000_000) public String historyJson;   // [{at, what}], newest last
    public Integer figuresFound;    // numbers spotted in the report so far, shown while the check runs
    // batch 3
    @Column(length = 80) public String client;   // the client or project it belongs to, the owner's own words
    public Integer reusedCount;     // figures whose hand-set check was carried over from the earlier version
}
