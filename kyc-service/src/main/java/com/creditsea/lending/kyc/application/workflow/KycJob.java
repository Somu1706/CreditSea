package com.creditsea.lending.kyc.application.workflow;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

/**
 * Everything a workflow needs for one run.
 *
 * @param requestId    the attempt id
 * @param providerCode provider from the configuration used (e.g. {@code MOCK_CERSAI})
 * @param params       the type's configuration ({@code kyc_type_configs.params})
 * @param customer     identity data to verify, fetched from Customer Service
 * @param steps        records step progress
 * @param exchanges    records every provider call for audit
 */
public record KycJob(String requestId, String providerCode, JsonNode params, CustomerIdentity customer,
                     StepTracker steps, ExchangeRecorder exchanges) {

    /** The customer's declared identity, as held by Customer Service. */
    public record CustomerIdentity(String customerId, String fullName, LocalDate dateOfBirth, String gender, String pan) {

        @Override
        public String toString() {
            return "CustomerIdentity[" + customerId + "]";   // never print PII
        }
    }
}
