package com.creditsea.lending.auth.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** A signed-in device. A user may have several; each is revoked independently. */
@Entity
@Table(name = "sessions")
public class Session {

    @Id
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "identity_id", nullable = false)
    private String identityId;

    @Column(name = "auth_type", nullable = false)
    private String authType;

    @Column(name = "device_id")
    private String deviceId;

    @Column(name = "client_ip")
    private String clientIp;

    @Column(name = "user_agent")
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoke_reason")
    private String revokeReason;

    @Version
    private Long version;

    protected Session() {
    }

    public static Session start(String userId, String identityId, String authType, String deviceId, String clientIp,
                                String userAgent, Instant now, Instant expiresAt) {
        Session session = new Session();
        session.id = Ids.newId();
        session.userId = userId;
        session.identityId = identityId;
        session.authType = authType;
        session.deviceId = deviceId;
        session.clientIp = clientIp;
        session.userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(255, userAgent.length()));
        session.createdAt = now;
        session.lastSeenAt = now;
        session.expiresAt = expiresAt;
        return session;
    }

    public boolean isActiveAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    public void touch(Instant now, Instant newExpiry) {
        this.lastSeenAt = now;
        this.expiresAt = newExpiry;
    }

    public void revoke(Instant now, String reason) {
        if (revokedAt == null) {
            this.revokedAt = now;
            this.revokeReason = reason;
        }
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getAuthType() {
        return authType;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
