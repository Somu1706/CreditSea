package com.creditsea.lending.commons.crypto;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FieldEncryptorTest {

    static final String KEY_V1 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    static final String KEY_V2 = Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes());

    private final FieldEncryptor encryptor = new FieldEncryptor(Map.of("v1", KEY_V1), "v1");

    @Test
    void roundTripsAndPrefixesKeyId() {
        String stored = encryptor.encrypt("ABCPV1234K");

        assertThat(stored).startsWith("v1:").doesNotContain("ABCPV1234K");
        assertThat(encryptor.decrypt(stored)).isEqualTo("ABCPV1234K");
    }

    @Test
    void sameInputGivesDifferentCiphertextEachTime() {
        assertThat(encryptor.encrypt("1990-05-15")).isNotEqualTo(encryptor.encrypt("1990-05-15"));
    }

    @Test
    void passesNullThrough() {
        assertThat(encryptor.encrypt(null)).isNull();
        assertThat(encryptor.decrypt(null)).isNull();
    }

    @Test
    void detectsTampering() {
        String stored = encryptor.encrypt("ABCPV1234K");
        byte[] payload = Base64.getDecoder().decode(stored.substring(3));
        payload[payload.length - 1] ^= 0x01;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(payload);

        assertThatThrownBy(() -> encryptor.decrypt(tampered)).isInstanceOf(CryptoException.class);
    }

    @Test
    void rotationKeepsOldValuesReadableAndWritesWithNewKey() {
        String oldValue = encryptor.encrypt("secret");
        FieldEncryptor rotated = new FieldEncryptor(Map.of("v1", KEY_V1, "v2", KEY_V2), "v2");

        assertThat(rotated.decrypt(oldValue)).isEqualTo("secret");
        assertThat(rotated.needsRotation(oldValue)).isTrue();
        String newValue = rotated.encrypt("secret");
        assertThat(newValue).startsWith("v2:");
        assertThat(rotated.needsRotation(newValue)).isFalse();
    }

    @Test
    void refusesUnknownKeyIdsAndMalformedValues() {
        assertThatThrownBy(() -> encryptor.decrypt("v9:AAAA")).isInstanceOf(CryptoException.class);
        assertThatThrownBy(() -> encryptor.decrypt("no-separator")).isInstanceOf(CryptoException.class);
        assertThatThrownBy(() -> encryptor.decrypt("v1:AAAA")).isInstanceOf(CryptoException.class);
    }

    @Test
    void rejectsKeysThatAreNot256Bits() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new FieldEncryptor(Map.of("v1", shortKey), "v1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new FieldEncryptor(Map.of("v1", KEY_V1), "v2"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
