package com.creditsea.lending.auth.domain.method;

import java.util.Map;

/**
 * Strategy for one way of authenticating (mobile OTP today; email OTP, MPIN, biometric, SSO and
 * Aadhaar OTP later). The core flow (choose the method, create the user and identity on first
 * success, start a session, issue tokens, audit) is shared; a method only knows how to start
 * and how to check its own proof.
 *
 * <p>Adding a method means implementing this interface as a Spring bean and inserting its row in
 * {@code auth_method_config}. The registry picks it up by {@link #authType()}; no existing class
 * or table changes.
 */
public interface AuthMethod {

    /** Matches {@code auth_method_config.auth_type}, e.g. {@code MOBILE_OTP}. */
    String authType();

    /**
     * Starts authentication, e.g. sends an OTP.
     *
     * @param payload method-specific request fields (for mobile OTP: {@code mobile})
     */
    InitiateResult initiate(AuthMethodContext context, Map<String, Object> payload);

    /**
     * Checks the proof. Returns rather than throws on a wrong answer, so that the attempt counter
     * and lockout state it updated are committed before the caller reports the failure.
     *
     * @param payload method-specific request fields (for mobile OTP: {@code mobile}, {@code challengeId}, {@code otp})
     */
    VerificationResult verify(AuthMethodContext context, Map<String, Object> payload);
}
