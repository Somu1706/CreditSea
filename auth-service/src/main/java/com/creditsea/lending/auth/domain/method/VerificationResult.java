package com.creditsea.lending.auth.domain.method;

import com.creditsea.lending.commons.error.ErrorCode;

import java.util.Map;

/** Result of checking a proof: either the verified identity, or why it was rejected. */
public sealed interface VerificationResult {

    /**
     * @param identityType e.g. {@code MOBILE}
     * @param value        the identity value in normalised form (stored encrypted)
     * @param valueHash    its blind index
     * @param masked       display-safe form
     */
    record Verified(String identityType, String value, String valueHash, String masked) implements VerificationResult {
    }

    /** @param properties client-safe extras such as {@code remainingAttempts} or {@code retryAfterSeconds} */
    record Rejected(ErrorCode code, Map<String, Object> properties) implements VerificationResult {

        public static Rejected of(ErrorCode code) {
            return new Rejected(code, Map.of());
        }
    }
}
