package com.tallyproof.web.model;

import jakarta.persistence.*;

/** A key the app made for itself on first start. The private part is stored encrypted with the files key. */
@Entity @Table(name = "app_keys")
public class AppKey {
    @Id @Column(length = 60) public String name;
    @Column(length = 2000) public String publicKey;      // base64
    @Column(length = 4000) public String sealedPrivate;  // base64 of the Vault-sealed private key
}
