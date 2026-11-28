package com.creditsea.lending.bff.envelope;

import com.creditsea.lending.commons.error.FieldViolation;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The one response shape every public API returns, whichever service answered:
 * <pre>
 * { "success": true,  "data": {...}, "error": null, "meta": {"requestId": "...", "timestamp": "..."} }
 * { "success": false, "data": null,  "error": {"code": "...", "message": "...", "details": [...]}, "meta": {...} }
 * </pre>
 */
public record ApiResponse(boolean success, Object data, Error error, Meta meta) {

    public static ApiResponse ok(Object data, Meta meta) {
        return new ApiResponse(true, data, null, meta);
    }

    public static ApiResponse failure(Error error, Meta meta) {
        return new ApiResponse(false, null, error, meta);
    }

    /**
     * @param code    stable public error code
     * @param message client-safe message
     * @param details field-level problems (validation), if any
     * @param context client-safe extras, e.g. {@code retryAfterSeconds}, {@code remainingAttempts}
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Error(String code, String message, List<FieldViolation> details, Map<String, Object> context) {
    }

    /** @param warnings non-fatal problems, e.g. an optional part of an aggregated response was unavailable */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Meta(String requestId, Instant timestamp, String route, List<String> warnings) {
    }
}
