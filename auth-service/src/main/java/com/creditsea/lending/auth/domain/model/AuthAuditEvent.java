package com.creditsea.lending.auth.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Append-only security event. Holds hashes, ids and reason codes only: never an OTP, token or raw mobile. */
@Entity
@Table(name = "auth_audit_events")
public class AuthAuditEvent {

    public enum Type {
        OTP_SENT, OTP_SEND_FAILED, OTP_RESEND_BLOCKED, OTP_VERIFY_FAILED, OTP_EXPIRED, OTP_ATTEMPTS_EXHAUSTED,
        ACCOUNT_LOCKED, LOGIN_BLOCKED_LOCKED, LOGIN_SUCCEEDED, USER_CREATED, TOKEN_REFRESHED,
        REFRESH_TOKEN_REJECTED, REFRESH_TOKEN_REUSE_DETECTED, LOGOUT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "auth_type")
    private String authType;

    @Column(name = "user_id")
    private String userId;

    @Column(name = "identity_hash")
    private String identityHash;

    @Column(name = "session_id")
    private String sessionId;

    @Column(name = "challenge_id")
    private String challengeId;

    @Column(name = "reason_code")
    private String reasonCode;

    @Column(name = "client_ip")
    private String clientIp;

    @Column(name = "request_id")
    private String requestId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AuthAuditEvent() {
    }

    public AuthAuditEvent(Type type, String authType, String userId, String identityHash, String sessionId,
                          String challengeId, String reasonCode, String clientIp, String requestId, Instant createdAt) {
        this.eventType = type.name();
        this.authType = authType;
        this.userId = userId;
        this.identityHash = identityHash;
        this.sessionId = sessionId;
        this.challengeId = challengeId;
        this.reasonCode = reasonCode;
        this.clientIp = clientIp;
        this.requestId = requestId;
        this.createdAt = createdAt;
    }

    public String getEventType() {
        return eventType;
    }
}
