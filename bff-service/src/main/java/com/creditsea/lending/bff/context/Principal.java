package com.creditsea.lending.bff.context;

import java.time.Instant;

/** The authenticated caller, resolved from a verified access token and an active session. */
public record Principal(String userId, String sessionId, String authType, Instant expiresAt) {
}
