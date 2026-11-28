package com.creditsea.lending.commons.error;

/**
 * A single invalid field. {@code field} is the JSON path of the input, {@code message} is safe to
 * show to the client. The rejected value is deliberately never echoed back, because it may be PII.
 */
public record FieldViolation(String field, String message) {
}
