package com.creditsea.lending.commons.error;

/** Error codes shared by every service. Service-specific codes live in each service. */
public enum CommonErrorCode implements ErrorCode {

    VALIDATION_FAILED(422, "The request contains invalid fields."),
    MALFORMED_REQUEST(400, "The request could not be read."),
    MISSING_HEADER(400, "A required header is missing."),
    NOT_FOUND(404, "The requested resource was not found."),
    METHOD_NOT_ALLOWED(405, "This method is not supported for the resource."),
    UNSUPPORTED_MEDIA_TYPE(415, "This content type is not supported."),
    CONFLICT(409, "The request conflicts with the current state of the resource."),
    VERSION_CONFLICT(412, "The resource was modified by another request. Fetch it again and retry."),
    PRECONDITION_REQUIRED(428, "This request must include an If-Match header."),
    UNAUTHENTICATED_SERVICE(401, "A valid service token is required."),
    FORBIDDEN_CALLER(403, "This caller is not allowed to use this API."),
    RATE_LIMITED(429, "Too many requests. Try again later."),
    DOWNSTREAM_ERROR(502, "A dependent service failed."),
    DOWNSTREAM_TIMEOUT(504, "A dependent service did not respond in time."),
    SERVICE_UNAVAILABLE(503, "The service is temporarily unavailable."),
    INTERNAL_ERROR(500, "Something went wrong. Please try again.");

    private final int httpStatus;
    private final String defaultMessage;

    CommonErrorCode(int httpStatus, String defaultMessage) {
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

    /** Best-effort code for a bare HTTP status raised by the framework. */
    public static ErrorCode forStatus(int status) {
        return switch (status) {
            case 400 -> MALFORMED_REQUEST;
            case 401 -> UNAUTHENTICATED_SERVICE;
            case 403 -> FORBIDDEN_CALLER;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 409 -> CONFLICT;
            case 412 -> VERSION_CONFLICT;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 422 -> VALIDATION_FAILED;
            case 428 -> PRECONDITION_REQUIRED;
            case 429 -> RATE_LIMITED;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> status >= 500 ? INTERNAL_ERROR : MALFORMED_REQUEST;
        };
    }
}
