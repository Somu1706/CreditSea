package com.creditsea.lending.bff.envelope;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.error.FieldViolation;
import com.creditsea.lending.commons.web.RequestIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.time.Instant;
import java.util.List;

/**
 * Centralised error mapping for the BFF: every failure, from a rule, a downstream service, the
 * admin API or the framework, leaves as the standard envelope. No stack traces or internal
 * details reach the client.
 */
@RestControllerAdvice
public class BffExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(BffExceptionHandler.class);

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Object> gateway(GatewayException e) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(e.status());
        e.headers().forEach(builder::header);
        return builder.body(envelope(e.code(), e.getMessage(), e.details(), e));
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Object> api(ApiException e) {
        return ResponseEntity.status(e.errorCode().httpStatus())
                .body(envelope(e.errorCode().code(), e.getMessage(), e.violations(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception e) {
        log.error("Unhandled BFF error", e);
        BffErrorCode code = BffErrorCode.INTERNAL_ERROR;
        return ResponseEntity.status(code.httpStatus()).body(envelope(code.code(), code.defaultMessage(), List.of(), null));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        List<FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldViolation(error.getField(), error.getDefaultMessage())).toList();
        CommonErrorCode code = CommonErrorCode.VALIDATION_FAILED;
        return ResponseEntity.status(code.httpStatus()).body(envelope(code.code(), code.defaultMessage(), violations, null));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        var code = statusCode.value() == 404 ? BffErrorCode.ROUTE_NOT_FOUND : CommonErrorCode.forStatus(statusCode.value());
        return ResponseEntity.status(statusCode).headers(headers)
                .body(envelope(code.code(), code.defaultMessage(), List.of(), null));
    }

    static ApiResponse envelope(String code, String message, List<FieldViolation> details, GatewayException e) {
        return ApiResponse.failure(new ApiResponse.Error(code, message, details, e == null ? null : e.context()),
                new ApiResponse.Meta(RequestIds.current(), Instant.now(), null, null));
    }
}
