package com.creditsea.lending.commons.crypto;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Field-level encryption with AES-256-GCM.
 *
 * <p>Ciphertext format: {@code <keyId>:<base64(iv || ciphertext || tag)>}, for example
 * {@code v1:3q2+7w...}. The key ID prefix makes key rotation possible: new writes use the active
 * key, and old values stay readable for as long as their key remains in the key ring.
 *
 * <p>A fresh random 96-bit IV per value means equal plaintexts give different ciphertexts, so
 * encrypted columns cannot be searched or made unique. Use {@link BlindIndex} for that.
 */
public final class FieldEncryptor {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final Map<String, SecretKey> keys;
    private final String activeKeyId;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param base64Keys  key ring: key ID to base64-encoded 256-bit key
     * @param activeKeyId the key used for new encryptions; must be in the ring
     */
    public FieldEncryptor(Map<String, String> base64Keys, String activeKeyId) {
        Objects.requireNonNull(base64Keys, "base64Keys");
        if (!base64Keys.containsKey(activeKeyId)) {
            throw new IllegalArgumentException("Active encryption key '" + activeKeyId + "' is not in the key ring");
        }
        Map<String, SecretKey> ring = new HashMap<>();
        base64Keys.forEach((id, encoded) -> {
            if (id.isBlank() || id.contains(":")) {
                throw new IllegalArgumentException("Invalid encryption key id '" + id + "'");
            }
            byte[] raw = decodeKey(id, encoded);
            ring.put(id, new SecretKeySpec(raw, "AES"));
        });
        this.keys = Map.copyOf(ring);
        this.activeKeyId = activeKeyId;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeKeyId), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
            return activeKeyId + ":" + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        int separator = stored.indexOf(':');
        if (separator <= 0) {
            throw new CryptoException("Value is not in keyId:payload format");
        }
        String keyId = stored.substring(0, separator);
        SecretKey key = keys.get(keyId);
        if (key == null) {
            throw new CryptoException("Unknown encryption key id '" + keyId + "'");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(stored.substring(separator + 1));
            if (payload.length <= IV_BYTES) {
                throw new CryptoException("Ciphertext is too short");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES));
            byte[] plaintext = cipher.doFinal(payload, IV_BYTES, payload.length - IV_BYTES);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new CryptoException("Decryption failed (wrong key or tampered value)", e);
        }
    }

    /** True if the value was written with a key other than the active one and should be re-encrypted. */
    public boolean needsRotation(String stored) {
        return stored != null && !stored.startsWith(activeKeyId + ":");
    }

    static byte[] decodeKey(String id, String encoded) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(encoded == null ? "" : encoded.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Key '" + id + "' is not valid base64", e);
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalArgumentException("Key '" + id + "' must be exactly 32 bytes (256 bits), got " + raw.length);
        }
        return raw;
    }
}
