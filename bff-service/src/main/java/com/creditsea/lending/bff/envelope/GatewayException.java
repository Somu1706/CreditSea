package com.creditsea.lending.bff.envelope;

import com.creditsea.lending.commons.error.FieldViolation;

import java.util.List;
import java.util.Map;

/**
 * A request the gateway answers with an error envelope: a rule rejected it, routing failed, or a
 * downstream error was mapped. Carries everything needed to shape the response.
 */
public class GatewayException extends RuntimeException {

    private final int status;
    private final String code;
    private final List<FieldViolation> details;
    private final Map<String, Object> context;
    private final Map<String, String> headers;

    public GatewayException(int status, String code, String message, List<FieldViolation> details,
                            Map<String, Object> context, Map<String, String> headers) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details == null ? List.of() : details;
        this.context = context == null ? Map.of() : context;
        this.headers = headers == null ? Map.of() : headers;
    }

    public static GatewayException of(BffErrorCode code) {
        return new GatewayException(code.httpStatus(), code.code(), code.defaultMessage(), null, null, null);
    }

    public static GatewayException of(BffErrorCode code, Map<String, Object> context) {
        return new GatewayException(code.httpStatus(), code.code(), code.defaultMessage(), null, context, null);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldViolation> details() {
        return details;
    }

    public Map<String, Object> context() {
        return context;
    }

    public Map<String, String> headers() {
        return headers;
    }
}
