package com.creditsea.lending.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Auth Service settings. Secrets (OTP pepper, JWT private key) come from the environment.
 *
 * @param otpPepper       server-side secret mixed into every OTP hash, base64 (>= 32 bytes)
 * @param jwtIssuer       {@code iss} of access tokens
 * @param jwtAudience     {@code aud} of access tokens (the BFF)
 * @param accessTokenTtl  access token lifetime (15 minutes)
 * @param refreshTokenTtl refresh token lifetime; each rotation issues a fresh one (30 days)
 * @param jwtPrivateKey   base64-encoded PEM (PKCS#8) RSA key; empty in dev generates an ephemeral key
 */
@ConfigurationProperties("auth")
public record AuthProperties(
        String otpPepper,
        @DefaultValue("creditsea-auth") String jwtIssuer,
        @DefaultValue("creditsea-bff") String jwtAudience,
        @DefaultValue("15m") Duration accessTokenTtl,
        @DefaultValue("30d") Duration refreshTokenTtl,
        String jwtPrivateKey) {
}
