package com.creditsea.lending.commons.error;

import com.creditsea.lending.commons.web.RequestIds;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the RFC 9457 problem bodies that internal services return. Every body carries
 * {@code code} (a stable {@link ErrorCode}) and {@code requestId}, which is what the BFF keys its
 * error mapping on.
 */
public final class Problems {

    public static final String PROPERTY_CODE = "code";
    public static final String PROPERTY_REQUEST_ID = "requestId";
    public static final String PROPERTY_ERRORS = "errors";

    private Problems() {
    }

    public static ProblemDetail of(ErrorCode code, String message) {
        return of(code, message, List.of(), Map.of());
    }

    public static ProblemDetail of(ErrorCode code, String message, List<FieldViolation> violations,
                                   Map<String, Object> extra) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(code.httpStatus()),
                message == null ? code.defaultMessage() : message);
        problem.setProperty(PROPERTY_CODE, code.code());
        problem.setProperty(PROPERTY_REQUEST_ID, RequestIds.current());
        if (!violations.isEmpty()) {
            problem.setProperty(PROPERTY_ERRORS, violations);
        }
        extra.forEach(problem::setProperty);
        return problem;
    }

    /**
     * The same body as a plain map, for code that writes JSON without Spring MVC's message
     * converters (servlet filters, security entry points).
     */
    public static Map<String, Object> asMap(ErrorCode code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", HttpStatus.valueOf(code.httpStatus()).getReasonPhrase());
        body.put("status", code.httpStatus());
        body.put("detail", message == null ? code.defaultMessage() : message);
        body.put(PROPERTY_CODE, code.code());
        body.put(PROPERTY_REQUEST_ID, RequestIds.current());
        return body;
    }
}
