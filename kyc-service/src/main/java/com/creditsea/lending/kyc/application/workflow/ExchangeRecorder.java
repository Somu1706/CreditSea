package com.creditsea.lending.kyc.application.workflow;

import com.creditsea.lending.kyc.domain.model.KycProviderExchange;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycProviderExchangeRepository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes the regulatory audit trail: every request sent to a provider and every response, one row
 * per attempt (retries included). Payloads are encrypted by the entity's converter; the summary
 * holds only masked values.
 */
public class ExchangeRecorder {

    private final String requestId;
    private final String providerCode;
    private final KycProviderExchangeRepository repository;
    private final JsonMapper json;
    private final Clock clock;

    public ExchangeRecorder(String requestId, String providerCode, KycProviderExchangeRepository repository,
                            JsonMapper json, Clock clock) {
        this.requestId = requestId;
        this.providerCode = providerCode;
        this.repository = repository;
        this.json = json;
        this.clock = clock;
    }

    public void record(String stepId, String operation, int attempt, String requestPayload, String responsePayload,
                       Integer httpStatus, String outcome, long latencyMs, Map<String, Object> maskedFields) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("operation", operation);
        summary.put("attempt", attempt);
        summary.put("outcome", outcome);
        summary.put("httpStatus", httpStatus);
        summary.putAll(maskedFields);
        repository.save(new KycProviderExchange(requestId, stepId, providerCode, operation, attempt, requestPayload,
                responsePayload, json.writeValueAsString(summary), httpStatus, outcome, (int) latencyMs, clock.instant()));
    }
}
