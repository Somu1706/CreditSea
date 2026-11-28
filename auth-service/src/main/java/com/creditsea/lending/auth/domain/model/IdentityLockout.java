package com.creditsea.lending.auth.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.UpdateTimestamp;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Durable lockout state for one identity and method. Counts exhausted challenges inside a rolling
 * window; reaching the threshold locks the identity for a fixed duration.
 */
@Entity
@Table(name = "identity_lockouts")
@IdClass(IdentityLockout.Key.class)
public class IdentityLockout {

    @Id
    @Column(name = "identity_hash")
    private String identityHash;

    @Id
    @Column(name = "auth_type")
    private String authType;

    @Column(name = "failure_count", nullable = false)
    private int failureCount;

    @Column(name = "window_started_at", nullable = false)
    private Instant windowStartedAt;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_failure_at")
    private Instant lastFailureAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected IdentityLockout() {
    }

    public IdentityLockout(String identityHash, String authType, Instant now) {
        this.identityHash = identityHash;
        this.authType = authType;
        this.windowStartedAt = now;
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    /**
     * Counts one more exhausted challenge.
     *
     * @return true if this failure locked the identity
     */
    public boolean recordFailure(Instant now, int threshold, Duration window, Duration lockDuration) {
        if (now.isAfter(windowStartedAt.plus(window))) {
            failureCount = 0;
            windowStartedAt = now;
        }
        failureCount++;
        lastFailureAt = now;
        if (failureCount >= threshold) {
            lockedUntil = now.plus(lockDuration);
            failureCount = 0;
            windowStartedAt = now;
            return true;
        }
        return false;
    }

    public void reset(Instant now) {
        failureCount = 0;
        windowStartedAt = now;
        lockedUntil = null;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public int getFailureCount() {
        return failureCount;
    }

    /** Composite primary key. */
    public static class Key implements Serializable {
        private String identityHash;
        private String authType;

        public Key() {
        }

        public Key(String identityHash, String authType) {
            this.identityHash = identityHash;
            this.authType = authType;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key key && Objects.equals(identityHash, key.identityHash)
                    && Objects.equals(authType, key.authType);
        }

        @Override
        public int hashCode() {
            return Objects.hash(identityHash, authType);
        }
    }
}
