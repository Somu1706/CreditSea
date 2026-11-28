package com.creditsea.lending.commons.security;

import com.creditsea.lending.commons.id.Ids;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Signs short-lived service tokens (HS256 JWTs) that identify this service to the one it calls.
 *
 * <p>Claims: {@code iss} = this service, {@code aud} = the callee, {@code iat}/{@code exp} a
 * {@code ttl} apart (60 s by default), {@code jti} unique per token. A captured token is only
 * useful against one service for about a minute.
 */
public class ServiceTokenSigner {

    public static final String HEADER = "X-Service-Token";

    private final String issuer;
    private final MACSigner signer;
    private final Duration ttl;
    private final Clock clock;

    public ServiceTokenSigner(String issuer, String secret, Duration ttl, Clock clock) {
        this.issuer = requireText(issuer, "service name");
        this.signer = macSigner(secret);
        this.ttl = ttl;
        this.clock = clock;
    }

    /** Signs a token addressed to {@code audience} (the callee's service name). */
    public String sign(String audience) {
        Instant now = clock.instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(requireText(audience, "audience"))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ttl)))
                .jwtID(Ids.newId())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign service token", e);
        }
        return jwt.serialize();
    }

    public String issuer() {
        return issuer;
    }

    static MACSigner macSigner(String secret) {
        byte[] bytes = requireText(secret, "service secret").getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalArgumentException("Service secrets must be at least 32 bytes long");
        }
        try {
            return new MACSigner(bytes);
        } catch (JOSEException e) {
            throw new IllegalArgumentException("Invalid service secret", e);
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing " + name);
        }
        return value;
    }
}
