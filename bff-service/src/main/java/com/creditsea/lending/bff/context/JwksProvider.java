package com.creditsea.lending.bff.context;

import com.creditsea.lending.bff.config.BffProperties;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The Auth Service's public signing keys, so access tokens are verified locally with no network
 * call per request. Held in memory, shared through Redis ({@code bff:jwks}, 1 h), fetched from
 * Auth when a token names a key id we do not know (key rotation), at most every 30 seconds.
 */
@Component
public class JwksProvider {

    static final String REDIS_KEY = "bff:jwks";
    private static final Logger log = LoggerFactory.getLogger(JwksProvider.class);
    private static final Duration MIN_REFRESH_GAP = Duration.ofSeconds(30);

    private final AuthServiceClient auth;
    private final StringRedisTemplate redis;
    private final BffProperties properties;
    private final Clock clock;
    private volatile JWKSet keys = new JWKSet();
    private volatile Instant lastFetch = Instant.EPOCH;

    public JwksProvider(AuthServiceClient auth, StringRedisTemplate redis, BffProperties properties, Clock clock) {
        this.auth = auth;
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public Optional<RSAKey> key(String kid) {
        Optional<RSAKey> found = find(keys, kid);
        if (found.isPresent()) {
            return found;
        }
        reload();
        return find(keys, kid);
    }

    private synchronized void reload() {
        String cached = readRedis();
        if (cached != null) {
            JWKSet parsed = parse(cached);
            if (parsed != null && !parsed.getKeys().isEmpty() && !parsed.equals(keys)) {
                keys = parsed;
                return;
            }
        }
        if (Duration.between(lastFetch, clock.instant()).compareTo(MIN_REFRESH_GAP) < 0) {
            return;
        }
        lastFetch = clock.instant();
        String fetched = auth.jwks();
        JWKSet parsed = parse(fetched);
        if (parsed != null) {
            keys = parsed;
            writeRedis(fetched);
        }
    }

    private static Optional<RSAKey> find(JWKSet set, String kid) {
        JWK key = kid == null ? null : set.getKeyByKeyId(kid);
        return key instanceof RSAKey rsa ? Optional.of(rsa) : Optional.empty();
    }

    private static JWKSet parse(String json) {
        try {
            return json == null ? null : JWKSet.parse(json);
        } catch (ParseException e) {
            log.warn("Ignoring unparseable JWKS");
            return null;
        }
    }

    private String readRedis() {
        try {
            return redis.opsForValue().get(REDIS_KEY);
        } catch (DataAccessException e) {
            return null;
        }
    }

    private void writeRedis(String json) {
        try {
            redis.opsForValue().set(REDIS_KEY, json, properties.jwksCacheTtl());
        } catch (DataAccessException e) {
            log.warn("Could not cache JWKS in Redis: {}", e.getClass().getSimpleName());
        }
    }
}
