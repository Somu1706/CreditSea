package com.creditsea.lending.customer.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** PAN format rules: five letters, four digits, one letter (AAAAA9999A), stored upper-case. */
public final class Pan {

    public static final Pattern FORMAT = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");

    private Pan() {
    }

    public static String normalise(String pan) {
        return pan == null ? null : pan.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isValid(String pan) {
        return pan != null && FORMAT.matcher(normalise(pan)).matches();
    }
}
