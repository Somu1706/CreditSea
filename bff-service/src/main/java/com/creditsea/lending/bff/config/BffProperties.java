package com.creditsea.lending.bff.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * BFF settings.
 *
 * @param routeRefreshInterval how often the route-config fingerprint is checked for changes
 * @param routeSnapshotTtl     TTL of the route-config snapshot cached in Redis
 * @param sessionCacheTtl      upper bound on how long a session check is cached (also capped by token expiry)
 * @param customerContextTtl   how long customer id and status are cached per user
 * @param jwksCacheTtl         TTL of the Auth Service's public keys in Redis
 * @param trustForwardedFor    use the first X-Forwarded-For hop as client IP (only behind a trusted proxy)
 * @param maxBodySize          largest request body accepted
 * @param tokenIssuer          required {@code iss} of access tokens
 * @param tokenAudience        required {@code aud} of access tokens
 * @param authServiceUrl       Auth Service base URL, for JWKS and introspection
 * @param customerServiceUrl   Customer Service base URL, for customer context lookups
 * @param internalCallTimeout  timeout of those internal lookups
 */
@ConfigurationProperties("bff")
public record BffProperties(
        @DefaultValue("5s") Duration routeRefreshInterval,
        @DefaultValue("10m") Duration routeSnapshotTtl,
        @DefaultValue("60s") Duration sessionCacheTtl,
        @DefaultValue("30s") Duration customerContextTtl,
        @DefaultValue("1h") Duration jwksCacheTtl,
        @DefaultValue("false") boolean trustForwardedFor,
        @DefaultValue("1MB") DataSize maxBodySize,
        @DefaultValue("creditsea-auth") String tokenIssuer,
        @DefaultValue("creditsea-bff") String tokenAudience,
        String authServiceUrl,
        String customerServiceUrl,
        @DefaultValue("2s") Duration internalCallTimeout) {
}
