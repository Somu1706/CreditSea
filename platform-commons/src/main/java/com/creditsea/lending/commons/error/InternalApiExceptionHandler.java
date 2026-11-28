package com.creditsea.lending.commons.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Centralised error handling for internal services. Every error leaves the service as an
 * RFC 9457 problem body with a stable {@code code}; nothing else (stack traces, SQL, class names)
 * ever reaches the caller.
 *
 * <p>Extends {@link ResponseEntityExceptionHandler} so every standard Spring MVC failure (bad
 * JSON, unsupported media type, missing header, 404, 405, ...) gets the same treatment.
 */
@RestControllerAdvice
public class InternalApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(InternalApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApiException(ApiException ex) {
        ErrorCode code = ex.errorCode();
        if (code.httpStatus() >= 500) {
            log.error("Request failed with {}: {}", code.code(), ex.getMessage(), ex);
        } else {
            log.info("Request rejected with {}", code.code());
        }
        ProblemDetail body = Problems.of(code, ex.getMessage(), ex.violations(), ex.properties());
        return ResponseEntity.status(code.httpStatus()).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        CommonErrorCode code = CommonErrorCode.INTERNAL_ERROR;
        return ResponseEntity.status(code.httpStatus()).body(Problems.of(code, code.defaultMessage()));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers, HttpStatusCode status,
                                                                  WebRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            violations.add(new FieldViolation(error.getField(), error.getDefaultMessage()));
        }
        ex.getBindingResult().getGlobalErrors().forEach(error ->
                violations.add(new FieldViolation(error.getObjectName(), error.getDefaultMessage())));
        return validationFailed(violations);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
                                                                            HttpHeaders headers,
                                                                            HttpStatusCode status,
                                                                            WebRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String name = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(error ->
                    violations.add(new FieldViolation(name, error.getDefaultMessage())));
        });
        return validationFailed(violations);
    }

    /** Re-shapes every framework-generated error into our problem format with a stable code. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        ErrorCode code = CommonErrorCode.forStatus(statusCode.value());
        if (statusCode.is5xxServerError()) {
            log.error("Framework error {}", statusCode.value(), ex);
        }
        // Keep Spring's own detail for 4xx (it is generic, e.g. "Required header 'X' is not present").
        String detail = body instanceof ProblemDetail pd && pd.getDetail() != null && statusCode.is4xxClientError()
                ? pd.getDetail()
                : code.defaultMessage();
        ProblemDetail problem = Problems.of(code, detail);
        problem.setStatus(statusCode.value());
        return ResponseEntity.status(statusCode).headers(headers).body(problem);
    }

    private ResponseEntity<Object> validationFailed(List<FieldViolation> violations) {
        CommonErrorCode code = CommonErrorCode.VALIDATION_FAILED;
        return ResponseEntity.status(code.httpStatus())
                .body(Problems.of(code, code.defaultMessage(), violations, Map.of()));
    }
}
