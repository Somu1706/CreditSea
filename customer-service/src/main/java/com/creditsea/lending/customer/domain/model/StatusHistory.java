package com.creditsea.lending.customer.domain.model;

import com.creditsea.lending.customer.domain.CustomerStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One status transition: from, to, who, why, when, and the event that caused it. Append-only. */
@Entity
@Table(name = "customer_status_history")
public class StatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private String customerId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "from_status", updatable = false)
    private CustomerStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "to_status", nullable = false, updatable = false)
    private CustomerStatus toStatus;

    @Column(name = "changed_by", nullable = false, updatable = false)
    private String changedBy;

    @Column(nullable = false, updatable = false)
    private String reason;

    @Column(name = "reference_id", updatable = false)
    private String referenceId;

    @Column(name = "event_id", updatable = false)
    private String eventId;

    @Column(name = "request_id", updatable = false)
    private String requestId;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    protected StatusHistory() {
    }

    public StatusHistory(String customerId, CustomerStatus fromStatus, CustomerStatus toStatus, String changedBy,
                         String reason, String referenceId, String eventId, String requestId, Instant changedAt) {
        this.customerId = customerId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.changedBy = changedBy;
        this.reason = reason;
        this.referenceId = referenceId;
        this.eventId = eventId;
        this.requestId = requestId;
        this.changedAt = changedAt;
    }

    public CustomerStatus getFromStatus() {
        return fromStatus;
    }

    public CustomerStatus getToStatus() {
        return toStatus;
    }

    public String getChangedBy() {
        return changedBy;
    }

    public String getReason() {
        return reason;
    }

    public String getReferenceId() {
        return referenceId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public Instant getChangedAt() {
        return changedAt;
    }
}
