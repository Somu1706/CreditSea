package com.creditsea.lending.kyc.application.workflow;

import com.creditsea.lending.kyc.domain.KycDecision;

import java.math.BigDecimal;
import java.util.List;

/**
 * Result of a workflow run, persisted atomically with the outbox event that notifies Customer
 * Service.
 *
 * @param decision        VERIFIED, REJECTED or FAILED
 * @param reason          machine-readable reason, e.g. {@code CKYC_VERIFIED}, {@code NAME_MISMATCH}
 * @param referenceNumber provider reference (CKYC number), stored encrypted
 * @param extractedData   identity data returned by the provider as JSON, stored encrypted
 * @param matches         per-attribute comparison results
 * @param documents       documents gathered (references only)
 * @param kycAddress      address to store on the customer when verified
 * @param addressSource   source label for that address, e.g. {@code CKYC}
 */
public record WorkflowOutcome(KycDecision decision, String reason, String referenceNumber, String extractedData,
                              List<Match> matches, List<Document> documents, Address kycAddress, String addressSource) {

    public static WorkflowOutcome failed(String reason) {
        return new WorkflowOutcome(KycDecision.FAILED, reason, null, null, List.of(), List.of(), null, null);
    }

    public static WorkflowOutcome rejected(String reason) {
        return new WorkflowOutcome(KycDecision.REJECTED, reason, null, null, List.of(), List.of(), null, null);
    }

    public record Match(String attribute, String algorithm, BigDecimal score, BigDecimal threshold, boolean passed) {
    }

    public record Document(String docType, String storageRef, String mimeType) {
    }

    public record Address(String line1, String line2, String city, String district, String state, String pincode) {
    }
}
