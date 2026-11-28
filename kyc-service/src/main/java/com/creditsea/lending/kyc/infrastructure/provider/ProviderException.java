package com.creditsea.lending.kyc.infrastructure.provider;

/**
 * A provider call that did not produce a usable answer. {@link Kind#isTransient()} decides whether
 * a retry may help: timeouts and 5xx/unreachable may clear up; a 4xx means our request was refused
 * and retrying would not change that.
 */
public class ProviderException extends RuntimeException {

    public enum Kind {
        TIMEOUT(true), UNAVAILABLE(true), REJECTED(false);

        private final boolean transientFailure;

        Kind(boolean transientFailure) {
            this.transientFailure = transientFailure;
        }

        public boolean isTransient() {
            return transientFailure;
        }
    }

    private final Kind kind;
    private final Integer httpStatus;
    private final String responseBody;
    private final long latencyMs;

    public ProviderException(Kind kind, Integer httpStatus, String responseBody, long latencyMs, String message) {
        super(message);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
        this.latencyMs = latencyMs;
    }

    public Kind kind() {
        return kind;
    }

    public Integer httpStatus() {
        return httpStatus;
    }

    public String responseBody() {
        return responseBody;
    }

    public long latencyMs() {
        return latencyMs;
    }
}
