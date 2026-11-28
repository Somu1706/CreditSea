package com.creditsea.lending.kyc.domain;

/**
 * Status of a KYC attempt. IN_PROGRESS until a decision: VERIFIED (identity confirmed),
 * REJECTED (the registry disagreed or had no record), FAILED (technical: the registry could not
 * be used, so nothing was decided about the customer).
 */
public enum KycDecision {
    IN_PROGRESS, VERIFIED, REJECTED, FAILED;

    public boolean isTerminal() {
        return this != IN_PROGRESS;
    }

    /** Customer status this outcome maps to. FAILED returns the customer to REGISTERED so they can retry. */
    public String customerStatus() {
        return switch (this) {
            case IN_PROGRESS -> "KYC_PENDING";
            case VERIFIED -> "KYC_VERIFIED";
            case REJECTED -> "KYC_REJECTED";
            case FAILED -> "REGISTERED";
        };
    }
}
