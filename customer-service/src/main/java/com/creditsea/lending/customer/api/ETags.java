package com.creditsea.lending.customer.api;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;

/** Optimistic-locking version as an HTTP entity tag: version 3 travels as {@code "3"}. */
final class ETags {

    private ETags() {
    }

    static String of(long version) {
        return "\"" + version + "\"";
    }

    /** Parses {@code If-Match}; accepts {@code "3"}, {@code W/"3"} and bare {@code 3}. Null if absent. */
    static Long parseIfMatch(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String value = header.trim();
        if (value.startsWith("W/")) {
            value = value.substring(2);
        }
        value = value.replace("\"", "");
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new ApiException(CommonErrorCode.VERSION_CONFLICT, "If-Match does not match the current version.");
        }
    }
}
