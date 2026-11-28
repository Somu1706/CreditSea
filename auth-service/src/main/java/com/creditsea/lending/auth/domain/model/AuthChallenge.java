package com.creditsea.lending.auth.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * One authentication attempt in progress. For OTP it holds an HMAC of the code (never the code),
 * the expiry and the attempt counter. State changes go through the methods below so the rules
 * (expiry, attempt limit, single use) live in one place.
 */
@Entity
@Table(name = "auth_challenges")
public class AuthChallenge {

    public enum Status { PENDING, VERIFIED, EXPIRED, EXHAUSTED, SUPERSEDED }

    @Id
    private String id;

    @Column(name = "auth_type", nullable = false)
    private String authType;

    @Column(name = "identity_type", nullable = false)
    private String identityType;

    @Column(name = "identity_hash", nullable = false)
    private String identityHash;

    @Column(name = "user_id")
    private String userId;

    @Column(name = "secret_hash", nullable = false)
    private String secretHash;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private Status status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "delivery_reference")
    private String deliveryReference;

    @Column(name = "client_ip")
    private String clientIp;

    @Column(name = "device_id")
    private String deviceId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected AuthChallenge() {
    }

    /** Creates a challenge; the caller hashes the secret with this challenge's id (see {@link #getId()}). */
    public static AuthChallenge create(String id, String authType, String identityType, String identityHash,
                                       String secretHash, int maxAttempts, Instant expiresAt,
                                       String clientIp, String deviceId) {
        AuthChallenge challenge = new AuthChallenge();
        challenge.id = id;
        challenge.authType = authType;
        challenge.identityType = identityType;
        challenge.identityHash = identityHash;
        challenge.secretHash = secretHash;
        challenge.status = Status.PENDING;
        challenge.maxAttempts = maxAttempts;
        challenge.expiresAt = expiresAt;
        challenge.clientIp = clientIp;
        challenge.deviceId = deviceId;
        return challenge;
    }

    public static String newId() {
        return Ids.newId();
    }

    public boolean isPending() {
        return status == Status.PENDING;
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** Moves the expiry into the past, as if the OTP's lifetime had run out (dev tooling only). */
    public void expireNow(Instant now) {
        this.expiresAt = now.minusSeconds(1);
    }

    public void expire() {
        this.status = Status.EXPIRED;
    }

    public void supersede() {
        this.status = Status.SUPERSEDED;
    }

    /** Records a wrong guess; returns true if this was the last allowed attempt. */
    public boolean recordFailedAttempt() {
        attemptCount++;
        if (attemptCount >= maxAttempts) {
            status = Status.EXHAUSTED;
            return true;
        }
        return false;
    }

    public void markVerified(Instant when) {
        attemptCount++;
        status = Status.VERIFIED;
        verifiedAt = when;
    }

    public void setDeliveryReference(String deliveryReference) {
        this.deliveryReference = deliveryReference;
    }

    public int remainingAttempts() {
        return Math.max(0, maxAttempts - attemptCount);
    }

    public String getId() {
        return id;
    }

    public String getAuthType() {
        return authType;
    }

    public String getIdentityHash() {
        return identityHash;
    }

    public String getSecretHash() {
        return secretHash;
    }

    public Status getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
