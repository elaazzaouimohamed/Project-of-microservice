package com.msoa.auth;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Persistent revoked JWT blacklist (shared across restarts and Kubernetes replicas).
 * Stores only the SHA-256 hash of the token, never the raw JWT.
 */
@Entity
@Table(name = "revoked_tokens", indexes = @Index(name = "idx_revoked_expires_at", columnList = "expires_at"))
public class RevokedToken {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at", nullable = false)
    private Instant revokedAt;

    protected RevokedToken() {}

    public RevokedToken(String tokenHash, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.revokedAt = Instant.now();
    }

    public String getTokenHash() { return tokenHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
