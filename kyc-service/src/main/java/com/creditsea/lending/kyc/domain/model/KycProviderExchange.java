package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Regulatory audit record of one call to a KYC provider: the request and response as sent and
 * received (encrypted), plus a PII-free summary readable without decryption.
 */
@Entity
@Table(name = "kyc_provider_exchanges")
public class KycProviderExchange {

    @Id
    private String id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private String requestId;

    @Column(name = "step_id", updatable = false)
    private String stepId;

    @Column(name = "provider_code", nullable = false, updatable = false)
    private String providerCode;

    @Column(nullable = false, updatable = false)
    private String operation;

    @Column(name = "attempt_no", nullable = false, updatable = false)
    private int attemptNo;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "request_enc", nullable = false, updatable = false, columnDefinition = "mediumtext")
    private String requestPayload;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "response_enc", updatable = false, columnDefinition = "mediumtext")
    private String responsePayload;

    @Column(name = "masked_summary", updatable = false, columnDefinition = "json")
    private String maskedSummary;

    @Column(name = "http_status", updatable = false)
    private Integer httpStatus;

    @Column(nullable = false, updatable = false)
    private String outcome;

    @Column(name = "latency_ms", updatable = false)
    private Integer latencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected KycProviderExchange() {
    }

    public KycProviderExchange(String requestId, String stepId, String providerCode, String operation, int attemptNo,
                               String requestPayload, String responsePayload, String maskedSummary, Integer httpStatus,
                               String outcome, Integer latencyMs, Instant createdAt) {
        this.id = Ids.newId();
        this.requestId = requestId;
        this.stepId = stepId;
        this.providerCode = providerCode;
        this.operation = operation;
        this.attemptNo = attemptNo;
        this.requestPayload = requestPayload;
        this.responsePayload = responsePayload;
        this.maskedSummary = maskedSummary;
        this.httpStatus = httpStatus;
        this.outcome = outcome;
        this.latencyMs = latencyMs;
        this.createdAt = createdAt;
    }

    public String getOperation() {
        return operation;
    }

    public String getOutcome() {
        return outcome;
    }
}
