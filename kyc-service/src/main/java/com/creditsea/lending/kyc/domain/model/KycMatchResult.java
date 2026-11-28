package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** One compared attribute: score, threshold in force, verdict. */
@Entity
@Table(name = "kyc_match_results")
public class KycMatchResult {

    @Id
    private String id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private String requestId;

    @Column(nullable = false, updatable = false)
    private String attribute;

    @Column(nullable = false, updatable = false)
    private String algorithm;

    @Column(nullable = false, updatable = false, precision = 5, scale = 4)
    private BigDecimal score;

    @Column(updatable = false, precision = 5, scale = 4)
    private BigDecimal threshold;

    @Column(nullable = false, updatable = false)
    private boolean passed;

    @Column(updatable = false, columnDefinition = "json")
    private String details;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected KycMatchResult() {
    }

    public KycMatchResult(String requestId, String attribute, String algorithm, BigDecimal score, BigDecimal threshold,
                          boolean passed, String details, Instant createdAt) {
        this.id = Ids.newId();
        this.requestId = requestId;
        this.attribute = attribute;
        this.algorithm = algorithm;
        this.score = score;
        this.threshold = threshold;
        this.passed = passed;
        this.details = details;
        this.createdAt = createdAt;
    }

    public String getAttribute() {
        return attribute;
    }

    public String getAlgorithm() {
        return algorithm;
    }

    public BigDecimal getScore() {
        return score;
    }

    public BigDecimal getThreshold() {
        return threshold;
    }

    public boolean isPassed() {
        return passed;
    }
}
