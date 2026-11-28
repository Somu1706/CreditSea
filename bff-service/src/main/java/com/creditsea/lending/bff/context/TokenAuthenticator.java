package com.creditsea.lending.bff.context;

import com.creditsea.lending.bff.config.BffProperties;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Turns {@code Authorization: Bearer <jwt>} into a {@link Principal}, in two steps:
 * <ol>
 *     <li><b>Local verification</b> (no network): RS256 signature against the Auth Service's
 *         public key, issuer, audience and expiry. Forged and expired tokens stop here.</li>
 *     <li><b>Session check</b>: the token's session must still be active. The answer is cached in
 *         Redis ({@code bff:session:<sid>}) for at most 60 s and never past the token's expiry;
 *         logout through the BFF evicts it at once. So a revoked session is refused immediately when
 *         revoked via the BFF, and within 60 s otherwise.</li>
 * </ol>
 * Pure introspection would add an Auth call to every request; a pure JWT check could not honour
 * logout for 15 minutes. This hybrid avoids both.
 */
@Component
public class TokenAuthenticator {

    static final String SESSION_KEY_PREFIX = "bff:session:";
    private static final String REVOKED = "R";
    private static final Logger log = LoggerFactory.getLogger(TokenAuthenticator.class);

    private final JwksProvider jwks;
    private final AuthServiceClient auth;
    private final StringRedisTemplate redis;
    private final BffProperties properties;
    private final Clock clock;

    public TokenAuthenticator(JwksProvider jwks, AuthServiceClient auth, StringRedisTemplate redis,
                              BffProperties properties, Clock clock) {
        this.jwks = jwks;
        this.auth = auth;
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public Principal authenticate(String authorizationHeader) {
        String token = bearer(authorizationHeader);
        JWTClaimsSet claims = verifyLocally(token);
        Instant expiresAt = claims.getExpirationTime().toInstant();
        String userId = claims.getSubject();
        String sessionId = claim(claims, "sid");
        if (userId == null || sessionId == null) {
            throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
        }
        ensureSessionActive(token, userId, sessionId, expiresAt);
        return new Principal(userId, sessionId, authType(claims), expiresAt);
    }

    /** Forgets the cached session state, e.g. right after logout. */
    public void evictSession(String sessionId) {
        try {
            redis.delete(SESSION_KEY_PREFIX + sessionId);
        } catch (DataAccessException e) {
            log.warn("Could not evict session cache: {}", e.getClass().getSimpleName());
        }
    }

    private JWTClaimsSet verifyLocally(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) {
                throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
            }
            RSAKey key = jwks.key(jwt.getHeader().getKeyID())
                    .orElseThrow(() -> GatewayException.of(BffErrorCode.UNAUTHENTICATED));
            if (!jwt.verify(new RSASSAVerifier(key))) {
                throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!properties.tokenIssuer().equals(claims.getIssuer())
                    || claims.getAudience() == null || !claims.getAudience().contains(properties.tokenAudience())
                    || claims.getExpirationTime() == null) {
                throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
            }
            if (!clock.instant().isBefore(claims.getExpirationTime().toInstant())) {
                throw GatewayException.of(BffErrorCode.TOKEN_EXPIRED);
            }
            return claims;
        } catch (ParseException | JOSEException e) {
            throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
        }
    }

    private void ensureSessionActive(String token, String userId, String sessionId, Instant expiresAt) {
        String key = SESSION_KEY_PREFIX + sessionId;
        String cached = readCache(key);
        if (cached != null) {
            if (cached.equals(REVOKED) || !cached.equals("A:" + userId)) {
                throw GatewayException.of(BffErrorCode.SESSION_REVOKED);
            }
            return;
        }
        AuthServiceClient.Introspection introspection = auth.introspect(token);
        boolean active = introspection.active() && userId.equals(introspection.userId())
                && sessionId.equals(introspection.sessionId());
        Duration ttl = min(properties.sessionCacheTtl(), Duration.between(clock.instant(), expiresAt));
        writeCache(key, active ? "A:" + userId : REVOKED, active ? ttl : properties.sessionCacheTtl());
        if (!active) {
            throw GatewayException.of(BffErrorCode.SESSION_REVOKED);
        }
    }

    private String readCache(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("Session cache unavailable, introspecting directly: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeCache(String key, String value, Duration ttl) {
        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException e) {
            log.warn("Could not cache session state: {}", e.getClass().getSimpleName());
        }
    }

    private static String bearer(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7) || header.length() <= 7) {
            throw GatewayException.of(BffErrorCode.UNAUTHENTICATED);
        }
        return header.substring(7).trim();
    }

    private static String claim(JWTClaimsSet claims, String name) {
        try {
            return claims.getStringClaim(name);
        } catch (ParseException e) {
            return null;
        }
    }

    private static String authType(JWTClaimsSet claims) {
        try {
            List<String> amr = claims.getStringListClaim("amr");
            return Optional.ofNullable(amr).filter(l -> !l.isEmpty()).map(l -> l.getFirst().toUpperCase(Locale.ROOT)).orElse(null);
        } catch (ParseException e) {
            return null;
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
