package com.creditsea.lending.commons.error;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The one exception type services throw for expected business failures. The exception handler
 * turns it into an RFC 9457 problem response carrying {@link ErrorCode#code()}.
 *
 * <p>Messages must be client-safe: no PII, no identifiers that leak other customers' data, no
 * stack traces or SQL.
 */
public class ApiException extends RuntimeException {

    private final transient ErrorCode errorCode;
    private final List<FieldViolation> violations;
    private final Map<String, Object> properties;

    public ApiException(ErrorCode errorCode) {
        this(errorCode, errorCode.defaultMessage(), List.of(), Map.of());
    }

    public ApiException(ErrorCode errorCode, String message) {
        this(errorCode, message, List.of(), Map.of());
    }

    public ApiException(ErrorCode errorCode, String message, List<FieldViolation> violations,
                        Map<String, Object> properties) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.violations = List.copyOf(violations);
        this.properties = Map.copyOf(properties);
    }

    /** Adds client-safe extra properties to the problem body, e.g. {@code retryAfterSeconds}. */
    public static ApiException withProperties(ErrorCode errorCode, String message, Map<String, Object> properties) {
        return new ApiException(errorCode, message, List.of(), properties);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public List<FieldViolation> violations() {
        return violations;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
