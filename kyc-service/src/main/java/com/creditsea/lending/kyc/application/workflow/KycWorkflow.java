package com.creditsea.lending.kyc.application.workflow;

import java.util.List;

/**
 * One verification type (CKYC today; OKYC, DigiLocker, Video KYC, PAN verification later).
 *
 * <p>The platform does everything around a workflow: creating the attempt, leasing it to a
 * worker, loading the customer's identity data, recording steps and provider exchanges,
 * persisting the decision and notifying Customer Service. A workflow only runs its own steps and
 * returns a {@link WorkflowOutcome}. Adding a type is a new bean plus rows in {@code kyc_types}
 * and {@code kyc_type_configs}.
 */
public interface KycWorkflow {

    /** Matches {@code kyc_types.code}, e.g. {@code CKYC}. */
    String kycType();

    /** Steps in order, recorded as {@code kyc_request_steps} when the attempt is created. */
    List<String> stepNames();

    /** Runs the verification. Must not throw for expected outcomes (not found, mismatch, provider down). */
    WorkflowOutcome run(KycJob job);
}
