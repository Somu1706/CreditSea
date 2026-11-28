package com.creditsea.lending.commons.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceTokenTest {

    static final String BFF_SECRET = "bff-secret-that-is-at-least-32-bytes!";
    static final String KYC_SECRET = "kyc-secret-that-is-at-least-32-bytes!";
    static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ServiceTokenSigner bffSigner = new ServiceTokenSigner("bff", BFF_SECRET, Duration.ofSeconds(60), clock);
    private final ServiceTokenVerifier customerVerifier = new ServiceTokenVerifier("customer-service",
            Map.of("bff", BFF_SECRET, "kyc-service", KYC_SECRET), Duration.ofSeconds(30), clock);

    @Test
    void acceptsTokenFromKnownCallerAddressedToThisService() {
        assertThat(customerVerifier.verify(bffSigner.sign("customer-service"))).isEqualTo("bff");
    }

    @Test
    void rejectsTokenAddressedToAnotherService() {
        String token = bffSigner.sign("kyc-service");
        assertThatThrownBy(() -> customerVerifier.verify(token))
                .isInstanceOf(InvalidServiceTokenException.class).hasMessageContaining("addressed");
    }

    @Test
    void rejectsUnknownCaller() {
        ServiceTokenSigner stranger = new ServiceTokenSigner("stranger", "stranger-secret-at-least-32-bytes!!", Duration.ofSeconds(60), clock);
        assertThatThrownBy(() -> customerVerifier.verify(stranger.sign("customer-service")))
                .isInstanceOf(InvalidServiceTokenException.class).hasMessageContaining("issuer");
    }

    @Test
    void rejectsCallerImpersonationWithWrongSecret() {
        ServiceTokenSigner impostor = new ServiceTokenSigner("bff", KYC_SECRET, Duration.ofSeconds(60), clock);
        assertThatThrownBy(() -> customerVerifier.verify(impostor.sign("customer-service")))
                .isInstanceOf(InvalidServiceTokenException.class).hasMessageContaining("signature");
    }

    @Test
    void rejectsExpiredTokenBeyondClockSkew() {
        String token = bffSigner.sign("customer-service");
        ServiceTokenVerifier later = new ServiceTokenVerifier("customer-service", Map.of("bff", BFF_SECRET),
                Duration.ofSeconds(30), Clock.fixed(NOW.plusSeconds(91), ZoneOffset.UTC));
        assertThatThrownBy(() -> later.verify(token))
                .isInstanceOf(InvalidServiceTokenException.class).hasMessageContaining("expired");
    }

    @Test
    void toleratesSmallClockSkew() {
        String token = bffSigner.sign("customer-service");
        ServiceTokenVerifier slightlyLater = new ServiceTokenVerifier("customer-service", Map.of("bff", BFF_SECRET),
                Duration.ofSeconds(30), Clock.fixed(NOW.plusSeconds(80), ZoneOffset.UTC));
        assertThat(slightlyLater.verify(token)).isEqualTo("bff");
    }

    @Test
    void rejectsTokensWithExcessiveLifetime() throws Exception {
        String token = hs256(new JWTClaimsSet.Builder().issuer("bff").audience("customer-service")
                .issueTime(Date.from(NOW)).expirationTime(Date.from(NOW.plus(Duration.ofHours(1)))).build());
        assertThatThrownBy(() -> customerVerifier.verify(token))
                .isInstanceOf(InvalidServiceTokenException.class).hasMessageContaining("lifetime");
    }

    @Test
    void rejectsUnsignedAlgNoneTokens() {
        String token = new PlainJWT(new PlainHeader(), new JWTClaimsSet.Builder().issuer("bff")
                .audience("customer-service").issueTime(Date.from(NOW))
                .expirationTime(Date.from(NOW.plusSeconds(60))).build()).serialize();
        assertThatThrownBy(() -> customerVerifier.verify(token)).isInstanceOf(InvalidServiceTokenException.class);
    }

    @Test
    void rejectsGarbage() {
        assertThatThrownBy(() -> customerVerifier.verify("not-a-jwt")).isInstanceOf(InvalidServiceTokenException.class);
    }

    @Test
    void refusesShortSecrets() {
        assertThatThrownBy(() -> new ServiceTokenSigner("bff", "short", Duration.ofSeconds(60), clock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String hs256(JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(BFF_SECRET.getBytes()));
        return jwt.serialize();
    }
}
