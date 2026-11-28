package com.creditsea.lending.commons.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Verifies inbound service tokens. A token is accepted only if all of these hold:
 * <ol>
 *     <li>it is an HS256 JWT (no {@code alg=none}, no algorithm switching)</li>
 *     <li>its {@code iss} is a known caller, and the signature verifies with that caller's secret</li>
 *     <li>its {@code aud} names this service, so a token minted for another service is useless here</li>
 *     <li>it is within its validity window (allowing for clock skew) and was issued for at most
 *         {@link #MAX_LIFETIME}</li>
 * </ol>
 */
public class ServiceTokenVerifier {

    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);

    private final String self;
    private final Map<String, MACVerifier> callers;
    private final Duration clockSkew;
    private final Clock clock;

    public ServiceTokenVerifier(String self, Map<String, String> callerSecrets, Duration clockSkew, Clock clock) {
        this.self = self;
        Map<String, MACVerifier> verifiers = new HashMap<>();
        callerSecrets.forEach((caller, secret) -> verifiers.put(caller, macVerifier(secret)));
        this.callers = Map.copyOf(verifiers);
        this.clockSkew = clockSkew;
        this.clock = clock;
    }

    /**
     * @return the authenticated caller's name
     * @throws InvalidServiceTokenException if the token is not acceptable; the message is for logs only
     */
    public String verify(String token) {
        SignedJWT jwt;
        JWTClaimsSet claims;
        try {
            jwt = SignedJWT.parse(token);
            claims = jwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new InvalidServiceTokenException("Malformed service token");
        }
        if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())) {
            throw new InvalidServiceTokenException("Unexpected service token algorithm");
        }
        String caller = claims.getIssuer();
        MACVerifier verifier = caller == null ? null : callers.get(caller);
        if (verifier == null) {
            throw new InvalidServiceTokenException("Unknown service token issuer");
        }
        try {
            if (!jwt.verify(verifier)) {
                throw new InvalidServiceTokenException("Bad service token signature");
            }
        } catch (JOSEException e) {
            throw new InvalidServiceTokenException("Service token signature could not be verified");
        }
        if (claims.getAudience() == null || !claims.getAudience().contains(self)) {
            throw new InvalidServiceTokenException("Service token not addressed to this service");
        }
        if (claims.getIssueTime() == null || claims.getExpirationTime() == null) {
            throw new InvalidServiceTokenException("Service token lacks iat/exp");
        }
        Instant now = clock.instant();
        Instant issuedAt = claims.getIssueTime().toInstant();
        Instant expiresAt = claims.getExpirationTime().toInstant();
        if (expiresAt.plus(clockSkew).isBefore(now)) {
            throw new InvalidServiceTokenException("Service token expired");
        }
        if (issuedAt.minus(clockSkew).isAfter(now)) {
            throw new InvalidServiceTokenException("Service token issued in the future");
        }
        if (Duration.between(issuedAt, expiresAt).compareTo(MAX_LIFETIME) > 0) {
            throw new InvalidServiceTokenException("Service token lifetime too long");
        }
        return caller;
    }

    private static MACVerifier macVerifier(String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("Service secrets must be at least 32 bytes long");
        }
        try {
            return new MACVerifier(secret.getBytes(StandardCharsets.UTF_8));
        } catch (JOSEException e) {
            throw new IllegalArgumentException("Invalid service secret", e);
        }
    }
}
