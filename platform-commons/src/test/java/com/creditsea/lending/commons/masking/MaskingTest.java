package com.creditsea.lending.commons.masking;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MaskingTest {

    @Test
    void masksPanInTheAssignmentFormat() {
        assertThat(Masking.pan("ABCPV1234K")).isEqualTo("XXXXX1234X");
        assertThat(Masking.pan("abcpv1234k")).isEqualTo("XXXXX1234X");
        assertThat(Masking.pan("garbage")).isEqualTo("XXXXXXXXXX");
        assertThat(Masking.pan(null)).isNull();
    }

    @Test
    void masksMobileKeepingLastFourDigits() {
        assertThat(Masking.mobile("9876543210")).isEqualTo("XXXXXX3210");
        assertThat(Masking.mobile("+91 98765 43210")).isEqualTo("XXXXXX3210");
    }

    @Test
    void masksEmailLocalPart() {
        assertThat(Masking.email("rahul.verma@example.com")).isEqualTo("r***@example.com");
        assertThat(Masking.email("invalid")).isEqualTo("***");
    }

    @Test
    void redactsPiiAndTokensInFreeText() {
        String jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjMifQ.c2lnbmF0dXJl";
        String text = "pan=ABCPV1234K mobile=9876543210 alt=+919812345678 auth=Bearer abc.def.ghi token " + jwt;

        String masked = Masking.maskFreeText(text);

        assertThat(masked)
                .doesNotContain("ABCPV1234K", "9876543210", "9812345678", "abc.def.ghi", jwt)
                .contains("XXXXX1234X", "XXXXXX3210", "XXXXXX5678", "Bearer [REDACTED]", "[REDACTED_JWT]");
    }

    @Test
    void leavesOrdinaryNumbersAndIdsAlone() {
        String text = "request 01936f4e-8c1a-7d4e-9b3f-2a1c5e6f7a8b took 1234 ms at 1732801234567";
        assertThat(Masking.maskFreeText(text)).isEqualTo(text);
    }
}
