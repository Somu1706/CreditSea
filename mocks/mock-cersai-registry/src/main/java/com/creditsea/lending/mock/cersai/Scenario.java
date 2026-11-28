package com.creditsea.lending.mock.cersai;

/**
 * Registry behaviours, chosen by the first digit of the PAN's numeric block (position 6):
 * {@code ABCPV1234K} has numeric block 1234, so scenario 1. Any other PAN with the same digit
 * behaves the same, which lets every test run use a fresh, unique PAN.
 *
 * <pre>
 *  1  FOUND                 record matches the canonical test customer          → VERIFIED
 *  2  NOT_FOUND             no CKYC record                                       → REJECTED
 *  3  NAME_MISMATCH         record under a different name                        → REJECTED
 *  4  DOB_MISMATCH          record with a different date of birth                → REJECTED
 *  5  TIMEOUT               search hangs longer than the client's read timeout   → FAILED after retries
 *  6  TRANSIENT_THEN_FOUND  503 for the first two searches of a PAN, then found  → VERIFIED (shows retries)
 *  7  ERROR                 500 on every search                                  → FAILED after retries
 *  0, 8, 9                  treated as NOT_FOUND
 * </pre>
 */
public enum Scenario {
    FOUND, NOT_FOUND, NAME_MISMATCH, DOB_MISMATCH, TIMEOUT, TRANSIENT_THEN_FOUND, ERROR;

    public static Scenario forPan(String pan) {
        if (pan == null || pan.length() != 10) {
            return NOT_FOUND;
        }
        return switch (pan.charAt(5)) {
            case '1' -> FOUND;
            case '3' -> NAME_MISMATCH;
            case '4' -> DOB_MISMATCH;
            case '5' -> TIMEOUT;
            case '6' -> TRANSIENT_THEN_FOUND;
            case '7' -> ERROR;
            default -> NOT_FOUND;
        };
    }
}
