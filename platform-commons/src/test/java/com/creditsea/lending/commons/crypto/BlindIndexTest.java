package com.creditsea.lending.commons.crypto;

import org.junit.jupiter.api.Test;

import static com.creditsea.lending.commons.crypto.FieldEncryptorTest.KEY_V1;
import static com.creditsea.lending.commons.crypto.FieldEncryptorTest.KEY_V2;
import static org.assertj.core.api.Assertions.assertThat;

class BlindIndexTest {

    private final BlindIndex index = new BlindIndex(KEY_V1);

    @Test
    void isDeterministicAndNormalised() {
        String hash = index.hash("customer.pan", "ABCPV1234K");

        assertThat(hash).hasSize(64).matches("[0-9a-f]+");
        assertThat(index.hash("customer.pan", " abcpv1234k ")).isEqualTo(hash);
    }

    @Test
    void differentPurposesGiveUnrelatedHashes() {
        assertThat(index.hash("customer.pan", "ABCPV1234K"))
                .isNotEqualTo(index.hash("kyc.pan", "ABCPV1234K"));
    }

    @Test
    void dependsOnTheSecretKey() {
        assertThat(index.hash("customer.pan", "ABCPV1234K"))
                .isNotEqualTo(new BlindIndex(KEY_V2).hash("customer.pan", "ABCPV1234K"));
    }

    @Test
    void isNotAPlainSha256() {
        assertThat(index.hash("customer.pan", "ABCPV1234K")).isNotEqualTo(Hashing.sha256Hex("ABCPV1234K"));
    }
}
