package com.creditsea.lending.commons.web;

import com.creditsea.lending.commons.id.Ids;
import org.slf4j.MDC;

import java.util.regex.Pattern;

/**
 * Correlation-ID conventions shared by every service.
 *
 * <p>The BFF accepts a client-supplied {@code X-Request-Id} only if it is well-formed (so a client
 * cannot inject log-forging content), otherwise it mints one. Every service puts the value in the
 * logging MDC and forwards it on every outbound call.
 */
public final class RequestIds {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";

    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9._:-]{8,64}$");

    private RequestIds() {
    }

    /** Returns {@code candidate} if it is a safe correlation ID, otherwise a freshly generated one. */
    public static String sanitizeOrGenerate(String candidate) {
        if (candidate != null && VALID.matcher(candidate).matches()) {
            return candidate;
        }
        return Ids.newId();
    }

    /** The correlation ID of the current request or task, or {@code null} outside one. */
    public static String current() {
        return MDC.get(MDC_KEY);
    }
}
