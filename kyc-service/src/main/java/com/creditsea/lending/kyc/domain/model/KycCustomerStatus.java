package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.kyc.domain.KycDecision;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * Per-customer read model: latest attempt and effective result. "Effective" only changes on a real
 * decision (VERIFIED or REJECTED); a technical failure never overrides an earlier verification.
 */
@Entity
@Table(name = "kyc_customer_status")
public class KycCustomerStatus {

    @Id
    @Column(name = "customer_id")
    private String customerId;

    @Column(name = "latest_request_id", nullable = false)
    private String latestRequestId;

    @Column(name = "latest_status", nullable = false)
    private String latestStatus;

    @Column(name = "effective_request_id")
    private String effectiveRequestId;

    @Column(name = "effective_status")
    private String effectiveStatus;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected KycCustomerStatus() {
    }

    public KycCustomerStatus(String customerId) {
        this.customerId = customerId;
    }

    public void attemptStarted(String requestId) {
        this.latestRequestId = requestId;
        this.latestStatus = KycDecision.IN_PROGRESS.name();
    }

    public void attemptDecided(String requestId, KycDecision decision, Instant now) {
        if (requestId.equals(latestRequestId)) {
            this.latestStatus = decision.name();
        }
        if (decision == KycDecision.VERIFIED || decision == KycDecision.REJECTED) {
            if (!KycDecision.VERIFIED.name().equals(effectiveStatus) || decision == KycDecision.VERIFIED) {
                this.effectiveRequestId = requestId;
                this.effectiveStatus = decision.name();
            }
            if (decision == KycDecision.VERIFIED) {
                this.verifiedAt = now;
            }
        }
    }

    public boolean isVerified() {
        return KycDecision.VERIFIED.name().equals(effectiveStatus);
    }

    public String getLatestRequestId() {
        return latestRequestId;
    }

    public String getEffectiveStatus() {
        return effectiveStatus;
    }

    public String getEffectiveRequestId() {
        return effectiveRequestId;
    }
}
