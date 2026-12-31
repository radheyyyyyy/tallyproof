package com.tallyproof.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings, from application.properties or environment variables like TALLYPROOF_BASE_URL. */
@ConfigurationProperties(prefix = "tallyproof")
public record AppProps(
        String baseUrl,            // address people open, used in sign-in and proof links
        String dataDir,            // database, signing key and temporary uploads
        int freeChecksPerMonth,
        int maxUploadMb,
        int proofDays,             // proof links expire after this many days
        boolean secureCookies,     // true once served over https
        String mailFrom,
        int workers,               // checks run at the same time
        int queueSize,
        String aiUrl, String aiModel, String aiKey, // empty aiUrl = no AI, rules only
        String filesKey,           // base64 AES key; empty = keep it in the data folder (laptop)
        String signingKey,         // base64 Ed25519 private key (PKCS8); empty = data folder
        String signingPublicKey,   // base64 Ed25519 public key (X.509) that matches signingKey
        boolean behindProxy,       // true on a host like Render: the client's address is the last X-Forwarded-For entry
        String brevoKey,           // Brevo API key for sign-in emails over HTTPS (free hosts block mail ports)
        String mailFromName
) { }
