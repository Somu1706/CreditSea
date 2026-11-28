package com.creditsea.lending.commons.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Service-to-service authentication settings.
 *
 * <p>Every service has a name and its own signing secret. To call another service it signs a
 * short-lived token with its secret; the receiving service holds a copy of each allowed caller's
 * secret under {@code trusted-callers}.
 *
 * <pre>
 * platform.service-auth.service-name=customer-service
 * platform.service-auth.secret=${SVC_SECRET_CUSTOMER}
 * platform.service-auth.trusted-callers.bff=${SVC_SECRET_BFF}
 * platform.service-auth.trusted-callers.kyc-service=${SVC_SECRET_KYC}
 * platform.service-auth.superusers=evaluator        # dev only: Postman may call every internal API
 * </pre>
 *
 * @param enabled        turn the whole mechanism off (only for the mock providers)
 * @param serviceName    this service's identity: the {@code iss} of tokens it signs and the
 *                       {@code aud} it requires on tokens it receives
 * @param secret         this service's own HMAC secret, at least 32 characters
 * @param trustedCallers caller name to that caller's secret
 * @param superusers     callers allowed on every internal endpoint regardless of {@code @InternalApi}
 * @param tokenTtl       lifetime of tokens this service signs
 * @param clockSkew      tolerated clock difference between services
 * @param protectedPaths paths that require a service token
 * @param publicPaths    paths open without a token (health, JWKS, API docs)
 * @param denyUnmatched  reject any path that is neither protected nor public; the BFF turns this off
 *                       because its public routes are dynamic
 */
@ConfigurationProperties("platform.service-auth")
public record ServiceAuthProperties(
        @DefaultValue("true") boolean enabled,
        String serviceName,
        String secret,
        Map<String, String> trustedCallers,
        Set<String> superusers,
        @DefaultValue("60s") Duration tokenTtl,
        @DefaultValue("30s") Duration clockSkew,
        @DefaultValue("/internal/**") List<String> protectedPaths,
        @DefaultValue({"/actuator/health", "/actuator/health/**", "/actuator/info"}) List<String> publicPaths,
        @DefaultValue("true") boolean denyUnmatched) {

    public ServiceAuthProperties {
        trustedCallers = trustedCallers == null ? Map.of() : Map.copyOf(trustedCallers);
        superusers = superusers == null ? Set.of() : Set.copyOf(superusers);
    }
}
