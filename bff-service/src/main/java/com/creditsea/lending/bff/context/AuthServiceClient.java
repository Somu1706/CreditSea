package com.creditsea.lending.bff.context;

import com.creditsea.lending.bff.config.BffProperties;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.commons.http.InternalClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** The two Auth Service calls the BFF makes itself: public keys and session introspection. */
@Component
public class AuthServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceClient.class);

    private final RestClient client;

    public AuthServiceClient(InternalClientFactory clients, BffProperties properties) {
        this.client = clients.create(properties.authServiceUrl(), "auth-service", Duration.ofSeconds(1),
                properties.internalCallTimeout());
    }

    public String jwks() {
        try {
            return client.get().uri("/.well-known/jwks.json").retrieve().body(String.class);
        } catch (RestClientException e) {
            log.warn("Could not fetch JWKS: {}", e.getClass().getSimpleName());
            throw GatewayException.of(BffErrorCode.AUTH_UNAVAILABLE);
        }
    }

    public Introspection introspect(String accessToken) {
        try {
            Introspection result = client.post().uri("/internal/auth/introspect").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("token", accessToken)).retrieve().body(Introspection.class);
            return result == null ? Introspection.INACTIVE : result;
        } catch (RestClientException e) {
            log.warn("Introspection failed: {}", e.getClass().getSimpleName());
            throw GatewayException.of(BffErrorCode.AUTH_UNAVAILABLE);
        }
    }

    public record Introspection(boolean active, String userId, String sessionId, String authType, Instant expiresAt) {
        static final Introspection INACTIVE = new Introspection(false, null, null, null, null);
    }
}
