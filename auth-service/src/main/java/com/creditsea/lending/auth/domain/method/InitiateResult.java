package com.creditsea.lending.auth.domain.method;

import java.time.Instant;

/**
 * Outcome of starting authentication.
 *
 * @param challengeId         id the client sends back with its proof
 * @param expiresAt           when the challenge stops being accepted
 * @param resendAfterSeconds  how long before another challenge may be requested
 * @param maskedDestination   where it was sent, e.g. {@code XXXXXX3210}
 */
public record InitiateResult(String challengeId, Instant expiresAt, int resendAfterSeconds, String maskedDestination) {
}
