package com.creditsea.lending.auth.domain.method.mobile;

import com.creditsea.lending.commons.masking.Masking;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An Indian mobile number in canonical 10-digit form. Accepts common input variants
 * ({@code +91 98765 43210}, {@code 09876543210}, {@code 98765-43210}).
 */
public record MobileNumber(String value) {

    private static final Pattern CANONICAL = Pattern.compile("^[6-9][0-9]{9}$");

    public static Optional<MobileNumber> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String digits = raw.replaceAll("[\\s()-]", "");
        if (digits.startsWith("+91")) {
            digits = digits.substring(3);
        } else if (digits.length() == 12 && digits.startsWith("91")) {
            digits = digits.substring(2);
        } else if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return CANONICAL.matcher(digits).matches() ? Optional.of(new MobileNumber(digits)) : Optional.empty();
    }

    public String masked() {
        return Masking.mobile(value);
    }

    @Override
    public String toString() {
        return masked();   // never print the full number by accident
    }
}
