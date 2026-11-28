package com.creditsea.lending.bff.context;

import com.creditsea.lending.bff.config.BffProperties;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.commons.http.InternalClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.Optional;

/**
 * Resolves the signed-in user's customer id and lifecycle status, for {@code CUSTOMER_STATUS_IN}
 * rules and {@code {customerId}} in downstream paths.
 *
 * <p>Cached in Redis as {@code bff:ctx:user:<userId>} = {@code <customerId>:<status>} (or
 * {@code NONE} if not registered) for 30 s. Routes that change it (register, KYC initiate) evict it
 * with a POST rule, so the next request sees the new state. Failures fail closed: without the
 * context, a protected route is refused rather than guessed.
 */
@Component
public class CustomerContextResolver {

    static final String KEY_PREFIX = "bff:ctx:user:";
    private static final String NONE = "NONE";
    private static final Logger log = LoggerFactory.getLogger(CustomerContextResolver.class);

    private final RestClient customers;
    private final StringRedisTemplate redis;
    private final Duration ttl;

    public CustomerContextResolver(InternalClientFactory clients, StringRedisTemplate redis, BffProperties properties) {
        this.customers = clients.create(properties.customerServiceUrl(), "customer-service", Duration.ofSeconds(1),
                properties.internalCallTimeout());
        this.redis = redis;
        this.ttl = properties.customerContextTtl();
    }

    public Optional<CustomerContext> resolve(String userId) {
        String cached = read(KEY_PREFIX + userId);
        if (cached != null) {
            return decode(cached);
        }
        Optional<CustomerContext> context = fetch(userId);
        write(KEY_PREFIX + userId, context.map(c -> c.customerId() + ":" + c.status()).orElse(NONE));
        return context;
    }

    /** Bypasses the cache: asks Customer Service and caches the answer. */
    public Optional<CustomerContext> resolveFresh(String userId) {
        Optional<CustomerContext> context = fetch(userId);
        write(KEY_PREFIX + userId, context.map(c -> c.customerId() + ":" + c.status()).orElse(NONE));
        return context;
    }

    public void evict(String userId) {
        try {
            redis.delete(KEY_PREFIX + userId);
        } catch (DataAccessException e) {
            log.warn("Could not evict customer context: {}", e.getClass().getSimpleName());
        }
    }

    private Optional<CustomerContext> fetch(String userId) {
        try {
            Summary summary = customers.get().uri("/internal/customers/by-user/{userId}", userId)
                    .retrieve().body(Summary.class);
            return Optional.ofNullable(summary).map(s -> new CustomerContext(s.customerId(), s.status()));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            log.warn("Customer context lookup failed: {}", e.getClass().getSimpleName());
            throw GatewayException.of(BffErrorCode.DOWNSTREAM_UNAVAILABLE);
        }
    }

    private static Optional<CustomerContext> decode(String value) {
        if (NONE.equals(value)) {
            return Optional.empty();
        }
        int separator = value.lastIndexOf(':');
        return Optional.of(new CustomerContext(value.substring(0, separator), value.substring(separator + 1)));
    }

    private String read(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("Customer context cache unavailable: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void write(String key, String value) {
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException e) {
            log.warn("Could not cache customer context: {}", e.getClass().getSimpleName());
        }
    }

    record Summary(String customerId, String userId, String status, long version) {
    }
}
