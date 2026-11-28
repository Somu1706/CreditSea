package com.creditsea.lending.kyc.application;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Response bodies of the KYC internal API. No PII: names, PAN and DOB never leave in these. */
public final class KycDtos {

    private KycDtos() {
    }

    public record InitiateResponse(String kycRequestId, String kycType, String status, int attemptNo, Instant createdAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StepView(String name, String status, int attempts, Integer durationMs, String errorCode) {
    }

    public record MatchView(String attribute, String algorithm, BigDecimal score, BigDecimal threshold, boolean passed) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record KycRequestView(String kycRequestId, String customerId, String kycType, int attemptNo, String status,
                                 String decisionReason, String referenceNumber, boolean customerNotified,
                                 Instant createdAt, Instant completedAt, List<StepView> steps, List<MatchView> matchScores) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CustomerKycStatusView(String customerId, String effectiveStatus, String effectiveRequestId,
                                        KycRequestView latest) {
    }

    public record KycHistoryItem(String kycRequestId, String kycType, int attemptNo, String status, String decisionReason,
                                 Instant createdAt, Instant completedAt) {
    }
}
