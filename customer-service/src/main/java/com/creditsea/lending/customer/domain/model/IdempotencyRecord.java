package com.creditsea.lending.customer.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Stored outcome of a request made with an Idempotency-Key, replayed for retries. */
@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord {

    @Id
    private String id;

    @Column(nullable = false, updatable = false)
    private String scope;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private String ownerId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, updatable = false)
    private String requestHash;

    @Column(nullable = false)
    private String status;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "response_body_enc", columnDefinition = "mediumtext")
    private String responseBody;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected IdempotencyRecord() {
    }

    public static IdempotencyRecord start(String scope, String ownerId, String key, String requestHash,
                                          Instant now, Instant expiresAt) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.id = Ids.newId();
        record.scope = scope;
        record.ownerId = ownerId;
        record.idempotencyKey = key;
        record.requestHash = requestHash;
        record.status = "IN_PROGRESS";
        record.createdAt = now;
        record.expiresAt = expiresAt;
        return record;
    }

    public void complete(int responseStatus, String responseBody) {
        this.status = "COMPLETED";
        this.responseStatus = responseStatus;
        this.responseBody = responseBody;
    }

    public boolean isCompleted() {
        return "COMPLETED".equals(status);
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public String getId() {
        return id;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }
}
