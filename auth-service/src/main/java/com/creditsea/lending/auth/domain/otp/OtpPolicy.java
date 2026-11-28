package com.creditsea.lending.auth.domain.otp;

import tools.jackson.databind.JsonNode;

import java.time.Duration;

/**
 * OTP rules for a method, read from {@code auth_method_config.params}. Defaults are the
 * assignment's values, used for any key the row leaves out.
 */
public record OtpPolicy(int otpLength, Duration ttl, int maxAttempts, Duration resendCooldown,
                        int lockoutThreshold, Duration lockoutWindow, Duration lockoutDuration) {

    public static final OtpPolicy DEFAULT = new OtpPolicy(6, Duration.ofMinutes(5), 3, Duration.ofSeconds(30),
            2, Duration.ofHours(1), Duration.ofMinutes(30));

    public OtpPolicy {
        if (otpLength < 4 || otpLength > 10) {
            throw new IllegalArgumentException("otpLength must be between 4 and 10");
        }
        if (maxAttempts < 1 || lockoutThreshold < 1) {
            throw new IllegalArgumentException("maxAttempts and lockoutThreshold must be positive");
        }
    }

    public static OtpPolicy from(JsonNode params) {
        return new OtpPolicy(
                params.path("otpLength").asInt(DEFAULT.otpLength),
                Duration.ofSeconds(params.path("ttlSeconds").asLong(DEFAULT.ttl.toSeconds())),
                params.path("maxAttempts").asInt(DEFAULT.maxAttempts),
                Duration.ofSeconds(params.path("resendCooldownSeconds").asLong(DEFAULT.resendCooldown.toSeconds())),
                params.path("lockoutThreshold").asInt(DEFAULT.lockoutThreshold),
                Duration.ofSeconds(params.path("lockoutWindowSeconds").asLong(DEFAULT.lockoutWindow.toSeconds())),
                Duration.ofSeconds(params.path("lockoutDurationSeconds").asLong(DEFAULT.lockoutDuration.toSeconds())));
    }
}
