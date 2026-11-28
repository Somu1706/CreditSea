package com.creditsea.lending.auth.infrastructure.jwt;

import com.creditsea.lending.auth.config.AuthProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/**
 * The RSA key that signs access tokens. Loaded from {@code AUTH_JWT_PRIVATE_KEY} (base64 of a
 * PKCS#8 PEM). If none is configured, a key is generated at startup: fine for local runs, but
 * tokens stop validating after a restart, so production must configure one.
 *
 * <p>The key id ({@code kid}) is the RFC 7638 thumbprint, so verifiers can pick the right key
 * from the JWKS during a rotation.
 */
@Component
public class JwtKeyProvider {

    private static final Logger log = LoggerFactory.getLogger(JwtKeyProvider.class);

    private final RSAKey signingKey;

    public JwtKeyProvider(AuthProperties properties) {
        this.signingKey = load(properties.jwtPrivateKey());
    }

    public RSAKey signingKey() {
        return signingKey;
    }

    /** Public half only, as served at {@code /.well-known/jwks.json}. */
    public Map<String, Object> publicJwks() {
        return new JWKSet(signingKey.toPublicJWK()).toJSONObject(true);
    }

    private static RSAKey load(String configured) {
        try {
            RSAKey key;
            if (configured == null || configured.isBlank()) {
                log.warn("AUTH_JWT_PRIVATE_KEY is not set: generating an ephemeral signing key (development only)");
                key = new RSAKeyGenerator(2048).generate();
            } else {
                String pem = new String(Base64.getDecoder().decode(configured.trim()), StandardCharsets.UTF_8);
                JWK parsed = JWK.parseFromPEMEncodedObjects(pem);
                if (!(parsed instanceof RSAKey rsa) || !rsa.isPrivate()) {
                    throw new IllegalStateException("AUTH_JWT_PRIVATE_KEY must be an RSA private key");
                }
                key = rsa;
            }
            String kid = key.computeThumbprint().toString();
            return new RSAKey.Builder(key).keyID(kid).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not load the JWT signing key", e);
        }
    }
}
