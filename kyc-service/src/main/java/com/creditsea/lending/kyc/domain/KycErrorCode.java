package com.creditsea.lending.kyc.domain;

import com.creditsea.lending.commons.error.ErrorCode;

/** Error codes raised by the KYC Service. */
public enum KycErrorCode implements ErrorCode {

    KYC_TYPE_NOT_SUPPORTED(422, "This KYC type is not available."),
    KYC_IN_PROGRESS(409, "A KYC verification is already in progress."),
    KYC_ALREADY_VERIFIED(409, "KYC is already verified."),
    KYC_NOT_FOUND(404, "No KYC verification has been started yet."),
    KYC_REQUEST_NOT_FOUND(404, "KYC request not found.");

    private final int httpStatus;
    private final String defaultMessage;

    KycErrorCode(int httpStatus, String defaultMessage) {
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
