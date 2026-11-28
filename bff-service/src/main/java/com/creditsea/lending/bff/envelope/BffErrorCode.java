package com.creditsea.lending.bff.envelope;

import com.creditsea.lending.commons.error.ErrorCode;

/** Errors raised by the BFF itself (routing, rules, token and downstream handling). */
public enum BffErrorCode implements ErrorCode {

    ROUTE_NOT_FOUND(404, "No API exists at this path."),
    METHOD_NOT_ALLOWED(405, "This method is not supported for this path."),
    ROUTE_DISABLED(503, "This API is temporarily unavailable."),
    ROUTE_MISCONFIGURED(503, "This API is temporarily unavailable."),
    UNAUTHENTICATED(401, "Sign in to continue."),
    TOKEN_EXPIRED(401, "Your session has expired. Refresh your token or sign in again."),
    SESSION_REVOKED(401, "This session has ended. Please sign in again."),
    CUSTOMER_NOT_REGISTERED(403, "Complete registration first."),
    CUSTOMER_STATUS_NOT_ALLOWED(409, "This action is not available at your current stage."),
    RATE_LIMITED(429, "Too many requests. Please try again later."),
    RATE_LIMITER_UNAVAILABLE(503, "This action is temporarily unavailable. Please try again."),
    PAYLOAD_TOO_LARGE(413, "The request body is too large."),
    MALFORMED_REQUEST(400, "The request could not be read."),
    AUTH_UNAVAILABLE(503, "Sign-in is temporarily unavailable. Please try again."),
    DOWNSTREAM_TIMEOUT(504, "The service took too long to respond. Please try again."),
    DOWNSTREAM_UNAVAILABLE(503, "The service is temporarily unavailable. Please try again."),
    DOWNSTREAM_ERROR(502, "Something went wrong. Please try again."),
    INTERNAL_ERROR(500, "Something went wrong. Please try again.");

    private final int httpStatus;
    private final String defaultMessage;

    BffErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }
}
