package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.kyc.domain.KycDecision;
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
 * One KYC attempt, and the durable job the async worker runs. The worker claims it with a lease
 * ({@code lockedBy}/{@code lockedUntil}); if the worker dies the lease expires and another run
 * picks it up.
 */
@Entity
@Table(name = "kyc_requests")
public class KycRequest {

    @Id
    private String id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private String customerId;

    @Column(name = "kyc_type", nullable = false, updatable = false)
    private String kycType;

    @Column(name = "partner_code", nullable = false, updatable = false)
    private String partnerCode;

    @Column(name = "attempt_no", nullable = false, updatable = false)
    private int attemptNo;

    @Column(name = "config_id", nullable = false, updatable = false)
    private String configId;

    @Column(name = "provider_code", nullable = false, updatable = false)
    private String providerCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private KycDecision status;

    @Column(name = "decision_reason")
    private String decisionReason;

    @Column(name = "next_run_at")
    private Instant nextRunAt;

    @Column(name = "run_attempts", nullable = false)
    private int runAttempts;

    @Column(name = "locked_by")
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private String requestedBy;

    @Column(name = "request_id", updatable = false)
    private String requestId;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "customer_notified_at")
    private Instant customerNotifiedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected KycRequest() {
    }

    public static KycRequest start(String customerId, KycTypeConfig config, int attemptNo, String requestedBy,
                                   String requestId, Instant now) {
        KycRequest request = new KycRequest();
        request.id = Ids.newId();
        request.customerId = customerId;
        request.kycType = config.getKycType();
        request.partnerCode = config.getPartnerCode();
        request.attemptNo = attemptNo;
        request.configId = config.getId();
        request.providerCode = config.getProviderCode();
        request.status = KycDecision.IN_PROGRESS;
        request.nextRunAt = now;
        request.requestedBy = requestedBy;
        request.requestId = requestId;
        return request;
    }

    public void decide(KycDecision decision, String reason, Instant now) {
        this.status = decision;
        this.decisionReason = reason;
        this.completedAt = now;
        this.nextRunAt = null;
        this.lockedBy = null;
        this.lockedUntil = null;
    }

    public void rescheduleAfter(Instant when) {
        this.nextRunAt = when;
        this.lockedBy = null;
        this.lockedUntil = null;
    }

    public String getId() {
        return id;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getKycType() {
        return kycType;
    }

    public int getAttemptNo() {
        return attemptNo;
    }

    public String getConfigId() {
        return configId;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public KycDecision getStatus() {
        return status;
    }

    public String getDecisionReason() {
        return decisionReason;
    }

    public int getRunAttempts() {
        return runAttempts;
    }

    public String getRequestId() {
        return requestId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getCustomerNotifiedAt() {
        return customerNotifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
