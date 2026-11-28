package com.creditsea.lending.auth.api;

import com.creditsea.lending.auth.application.SessionService.Introspection;
import com.creditsea.lending.auth.application.SessionService.TokenPair;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Request and response bodies of the Auth internal API. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record InitiateResponse(String challengeId, String authType, String destination,
                                   long expiresInSeconds, int resendAfterSeconds) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresIn, String refreshToken,
                                long refreshExpiresIn, String userId, String sessionId,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean newUser) {

        static TokenResponse from(TokenPair pair, Boolean newUser, Clock clock) {
            Instant now = clock.instant();
            return new TokenResponse(pair.accessToken(), "Bearer",
                    secondsUntil(now, pair.accessTokenExpiresAt()),
                    pair.refreshToken(),
                    secondsUntil(now, pair.refreshTokenExpiresAt()),
                    pair.userId(), pair.sessionId(), newUser);
        }
    }

    /** Whole seconds left, rounded up, so a fresh 5-minute OTP reports 300 rather than 299. */
    static long secondsUntil(Instant now, Instant deadline) {
        long millis = Duration.between(now, deadline).toMillis();
        return millis <= 0 ? 0 : (millis + 999) / 1000;
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record LogoutRequest(Boolean allSessions) {
    }

    public record LogoutResponse(int sessionsRevoked) {
    }

    public record IntrospectRequest(@NotBlank String token) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IntrospectResponse(boolean active, String userId, String sessionId, String authType, Instant expiresAt) {
        static IntrospectResponse from(Introspection introspection) {
            return new IntrospectResponse(introspection.active(), introspection.userId(), introspection.sessionId(),
                    introspection.authType(), introspection.expiresAt());
        }
    }

    /** Verified identity value, returned only to Customer Service (it needs the real mobile). */
    public record IdentityResponse(String identityType, String value, String masked, Instant verifiedAt) {
    }
}
