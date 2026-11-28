package com.creditsea.lending.auth.infrastructure.jwt;

import com.creditsea.lending.auth.config.AuthProperties;
import com.creditsea.lending.commons.id.Ids;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Issues and checks RS256 access tokens. Claims carry identifiers only, never PII:
 * {@code sub} (user id), {@code sid} (session id), {@code amr} (method used), {@code iss},
 * {@code aud}, {@code iat}, {@code exp}, {@code jti}.
 */
@Component
public class AccessTokenCodec {

    private final JwtKeyProvider keys;
    private final AuthProperties properties;
    private final Clock clock;

    public AccessTokenCodec(JwtKeyProvider keys, AuthProperties properties, Clock clock) {
        this.keys = keys;
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedToken issue(String userId, String sessionId, String authType) {
        return issue(userId, sessionId, authType, properties.accessTokenTtl());
    }

    /** Issues a token with an explicit lifetime; a negative one yields an already-expired token (dev tooling). */
    public IssuedToken issue(String userId, String sessionId, String authType, java.time.Duration ttl) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(properties.jwtIssuer())
                .audience(properties.jwtAudience())
                .subject(userId)
                .claim("sid", sessionId)
                .claim("amr", List.of(authType.toLowerCase(Locale.ROOT)))
                .issueTime(Date.from(expiresAt.isBefore(now) ? expiresAt.minus(properties.accessTokenTtl()) : now))
                .expirationTime(Date.from(expiresAt))
                .jwtID(Ids.newId())
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(keys.signingKey().getKeyID())
                .type(JOSEObjectType.JWT)
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        try {
            jwt.sign(new RSASSASigner(keys.signingKey()));
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign access token", e);
        }
        return new IssuedToken(jwt.serialize(), expiresAt);
    }

    /** Signature, issuer, audience and expiry check. Empty if any fails. */
    public Optional<VerifiedToken> verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new RSASSAVerifier(keys.signingKey().toRSAPublicKey()))) {
                return Optional.empty();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Instant now = clock.instant();
            if (!properties.jwtIssuer().equals(claims.getIssuer())
                    || claims.getAudience() == null || !claims.getAudience().contains(properties.jwtAudience())
                    || claims.getExpirationTime() == null || !now.isBefore(claims.getExpirationTime().toInstant())) {
                return Optional.empty();
            }
            List<String> amr = claims.getStringListClaim("amr");
            return Optional.of(new VerifiedToken(claims.getSubject(), claims.getStringClaim("sid"),
                    amr == null || amr.isEmpty() ? null : amr.getFirst().toUpperCase(Locale.ROOT),
                    claims.getExpirationTime().toInstant()));
        } catch (ParseException | JOSEException e) {
            return Optional.empty();
        }
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }

    public record VerifiedToken(String userId, String sessionId, String authType, Instant expiresAt) {
    }
}
