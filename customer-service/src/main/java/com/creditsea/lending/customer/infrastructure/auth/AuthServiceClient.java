package com.creditsea.lending.customer.infrastructure.auth;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.http.InternalClientFactory;
import com.creditsea.lending.customer.domain.CustomerErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Reads the user's verified mobile number from the Auth Service, so registration never trusts a
 * number supplied by the client. A GET is safe to retry, so one retry absorbs a transient blip.
 */
@Component
public class AuthServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceClient.class);
    private static final int ATTEMPTS = 2;

    private final RestClient client;

    public AuthServiceClient(InternalClientFactory clients,
                             @Value("${clients.auth-service.base-url}") String baseUrl,
                             @Value("${clients.auth-service.connect-timeout:1s}") Duration connectTimeout,
                             @Value("${clients.auth-service.read-timeout:2s}") Duration readTimeout) {
        this.client = clients.create(baseUrl, "auth-service", connectTimeout, readTimeout);
    }

    public String verifiedMobile(String userId) {
        RestClientException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                List<Identity> identities = client.get()
                        .uri("/internal/auth/users/{userId}/identities", userId)
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() {
                        });
                return identities == null ? null : identities.stream()
                        .filter(identity -> "MOBILE".equals(identity.identityType()) && identity.verifiedAt() != null)
                        .map(Identity::value)
                        .findFirst()
                        .orElseThrow(() -> new ApiException(CustomerErrorCode.VERIFIED_MOBILE_NOT_FOUND));
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode().isSameCodeAs(HttpStatusCode.valueOf(404))) {
                    throw new ApiException(CustomerErrorCode.VERIFIED_MOBILE_NOT_FOUND);
                }
                log.error("Auth Service rejected identity lookup with {}", e.getStatusCode());
                throw new ApiException(CustomerErrorCode.AUTH_SERVICE_UNAVAILABLE);
            } catch (RestClientException e) {
                last = e;
                log.warn("Identity lookup attempt {} failed: {}", attempt, e.getClass().getSimpleName());
            }
        }
        log.error("Auth Service unavailable for identity lookup", last);
        throw new ApiException(CustomerErrorCode.AUTH_SERVICE_UNAVAILABLE);
    }

    record Identity(String identityType, String value, String masked, Instant verifiedAt) {
    }
}
