package com.creditsea.lending.commons.error;

/**
 * A stable, machine-readable error identifier with the HTTP status it maps to.
 *
 * <p>Each service declares its own enum implementing this interface, so codes are owned by the
 * service that raises them and the BFF can map them to public codes from configuration.
 */
public interface ErrorCode {

    /** Stable identifier, e.g. {@code OTP_EXPIRED}. Never localised, never changed once published. */
    String code();

    /** HTTP status to return for this error. */
    int httpStatus();

    /** Safe, client-facing default message. Must never contain PII or internals. */
    String defaultMessage();
}
