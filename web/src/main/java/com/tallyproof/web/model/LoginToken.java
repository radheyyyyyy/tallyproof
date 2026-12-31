package com.tallyproof.web.model;

import jakarta.persistence.*;
import java.time.Instant;

/** One emailed sign-in link. Only a hash of the token is stored. */
@Entity @Table(name = "login_tokens")
public class LoginToken {
    @Id public String tokenHash;
    @Column(nullable = false) public String email;
    public Instant expiresAt;
    public boolean used;
    /** hash of the 6-digit code sent in the same email; it works once, like the link, with at most 5 tries */
    public String codeHash;
    public Integer codeTries;
}
