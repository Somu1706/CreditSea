package com.creditsea.lending.commons.masking;

import java.util.regex.Pattern;

/**
 * PII masking for API responses and logs.
 *
 * <p>The field-level methods ({@link #pan}, {@link #mobile}, {@link #email}) are what code should
 * use. {@link #maskFreeText} is a last line of defence applied to every log line, catching values
 * that slipped into a message by mistake.
 */
public final class Masking {

    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");

    private static final Pattern PAN_IN_TEXT = Pattern.compile("\\b[A-Z]{5}([0-9]{4})[A-Z]\\b");
    private static final Pattern MOBILE_IN_TEXT = Pattern.compile("(?<![0-9])(?:\\+?91[- ]?)?[6-9][0-9]{5}([0-9]{4})(?![0-9])");
    private static final Pattern JWT_IN_TEXT = Pattern.compile("\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern BEARER_IN_TEXT = Pattern.compile("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]+");

    private Masking() {
    }

    /** {@code ABCPV1234K} becomes {@code XXXXX1234X}, the format the assignment specifies. */
    public static String pan(String pan) {
        if (pan == null) {
            return null;
        }
        String value = pan.trim().toUpperCase();
        if (!PAN.matcher(value).matches()) {
            return "XXXXXXXXXX";
        }
        return "XXXXX" + value.substring(5, 9) + "X";
    }

    /** {@code 9876543210} becomes {@code XXXXXX3210}. */
    public static String mobile(String mobile) {
        if (mobile == null) {
            return null;
        }
        String digits = mobile.replaceAll("[^0-9]", "");
        if (digits.length() < 4) {
            return "XXXX";
        }
        return "X".repeat(Math.max(0, Math.min(digits.length(), 10) - 4)) + digits.substring(digits.length() - 4);
    }

    /** {@code rahul.verma@example.com} becomes {@code r***@example.com}. */
    public static String email(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    /** Redacts PANs, Indian mobile numbers, JWTs and bearer tokens anywhere in a free-text string. */
    public static String maskFreeText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String masked = BEARER_IN_TEXT.matcher(text).replaceAll("Bearer [REDACTED]");
        masked = JWT_IN_TEXT.matcher(masked).replaceAll("[REDACTED_JWT]");
        masked = PAN_IN_TEXT.matcher(masked).replaceAll("XXXXX$1X");
        masked = MOBILE_IN_TEXT.matcher(masked).replaceAll("XXXXXX$1");
        return masked;
    }
}
