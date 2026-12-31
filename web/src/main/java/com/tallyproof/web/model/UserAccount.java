package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "users")
public class UserAccount {
    @Id public UUID id = UUID.randomUUID();
    @Column(unique = true, nullable = false) public String email;
    public Instant createdAt = Instant.now();
}
