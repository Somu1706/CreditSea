package com.creditsea.lending.commons.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Keyed, deterministic fingerprints (HMAC-SHA256) of sensitive values, for equality lookups and
 * UNIQUE constraints on columns that are stored encrypted.
 *
 * <p>Plain SHA-256 would not do: a PAN or mobile number has so little entropy that an attacker
 * holding the table could hash every possible value offline. With HMAC they also need this key,
 * which lives only in the service's environment and is separate from the encryption key.
 *
 * <p>Each call takes a {@code purpose} that is mixed into the MAC, so the same value hashed for
 * two different columns gives unrelated results and cannot be joined across tables.
 */
public final class BlindIndex {

    private static final String ALGORITHM = "HmacSHA256";
    private final SecretKeySpec key;

    public BlindIndex(String base64Key) {
        this.key = new SecretKeySpec(FieldEncryptor.decodeKey("blind-index", base64Key), ALGORITHM);
    }

    /**
     * @param purpose a fixed label for the column, e.g. {@code "customer.pan"}
     * @param value   the value; normalised by trimming and upper-casing first
     * @return 64-character lowercase hex digest
     */
    public String hash(String purpose, String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return HexFormat.of().formatHex(mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Blind index computation failed", e);
        }
    }
}
