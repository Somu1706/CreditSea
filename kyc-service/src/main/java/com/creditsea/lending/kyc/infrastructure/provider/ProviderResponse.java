package com.creditsea.lending.kyc.infrastructure.provider;

import tools.jackson.databind.JsonNode;

/** A successful provider response: parsed body plus what the audit trail needs. */
public record ProviderResponse(int httpStatus, JsonNode body, String rawBody, long latencyMs) {
}
