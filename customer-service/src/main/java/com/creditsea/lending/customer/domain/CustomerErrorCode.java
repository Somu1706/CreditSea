package com.creditsea.lending.customer.domain;

import com.creditsea.lending.commons.error.ErrorCode;

/** Error codes raised by the Customer Service. Messages are client-safe and contain no PII. */
public enum CustomerErrorCode implements ErrorCode {

    CUSTOMER_NOT_FOUND(404, "Customer not found."),
    CUSTOMER_ALREADY_EXISTS(409, "You are already registered."),
    PAN_ALREADY_REGISTERED(409, "This PAN is already registered with another account."),
    FIELD_LOCKED(422, "Some fields cannot be changed at this stage."),
    INVALID_STATUS_TRANSITION(409, "This status change is not allowed."),
    IDEMPOTENCY_KEY_REUSED(422, "This Idempotency-Key was already used with a different request."),
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "A request with this Idempotency-Key is still being processed."),
    VERIFIED_MOBILE_NOT_FOUND(422, "No verified mobile number was found for this user."),
    AUTH_SERVICE_UNAVAILABLE(503, "Registration is temporarily unavailable. Please try again.");

    private final int httpStatus;
    private final String defaultMessage;

    CustomerErrorCode(int httpStatus, String defaultMessage) {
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
