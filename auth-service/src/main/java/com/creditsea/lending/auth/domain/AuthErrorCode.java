package com.creditsea.lending.auth.domain;

import com.creditsea.lending.commons.error.ErrorCode;

/** Error codes raised by the Auth Service. Messages are client-safe and contain no PII. */
public enum AuthErrorCode implements ErrorCode {

    AUTH_METHOD_NOT_SUPPORTED(400, "This sign-in method is not available."),
    OTP_COOLDOWN(429, "Please wait before requesting another OTP."),
    OTP_INVALID(400, "The OTP is incorrect."),
    OTP_EXPIRED(400, "The OTP has expired. Request a new one."),
    OTP_NOT_ACTIVE(400, "This OTP is no longer valid. Request a new one."),
    OTP_ATTEMPTS_EXHAUSTED(423, "Too many incorrect attempts. This OTP is locked; request a new one."),
    ACCOUNT_LOCKED(423, "Too many failed sign-in attempts. Try again later."),
    ACCOUNT_DISABLED(403, "This account is disabled."),
    SMS_DELIVERY_FAILED(502, "We could not send the OTP right now. Please try again."),
    REFRESH_TOKEN_INVALID(401, "The session has expired. Please sign in again."),
    REFRESH_TOKEN_REUSED(401, "This session was ended for your security. Please sign in again."),
    SESSION_NOT_FOUND(404, "Session not found."),
    USER_NOT_FOUND(404, "User not found.");

    private final int httpStatus;
    private final String defaultMessage;

    AuthErrorCode(int httpStatus, String defaultMessage) {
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
