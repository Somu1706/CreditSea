package com.creditsea.lending.customer.domain;

import com.creditsea.lending.customer.application.validation.EligibleDateOfBirth;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.annotation.Annotation;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static com.creditsea.lending.customer.domain.CustomerStatus.KYC_PENDING;
import static com.creditsea.lending.customer.domain.CustomerStatus.KYC_REJECTED;
import static com.creditsea.lending.customer.domain.CustomerStatus.KYC_VERIFIED;
import static com.creditsea.lending.customer.domain.CustomerStatus.REGISTERED;
import static org.assertj.core.api.Assertions.assertThat;

/** Lifecycle transitions, field locking and the validation rules for PAN and age. */
class CustomerRulesTest {

    @Nested
    class Lifecycle {

        @ParameterizedTest
        @CsvSource({
                "REGISTERED,KYC_PENDING,true", "KYC_PENDING,KYC_VERIFIED,true", "KYC_PENDING,KYC_REJECTED,true",
                "KYC_PENDING,REGISTERED,true", "KYC_REJECTED,KYC_PENDING,true",
                "REGISTERED,KYC_VERIFIED,false", "REGISTERED,KYC_REJECTED,false", "KYC_VERIFIED,KYC_PENDING,false",
                "KYC_VERIFIED,KYC_REJECTED,false", "KYC_REJECTED,KYC_VERIFIED,false", "KYC_PENDING,KYC_PENDING,false"
        })
        void allowsOnlyTheDocumentedTransitions(CustomerStatus from, CustomerStatus to, boolean allowed) {
            assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
        }

        @Test
        void identityFieldsLockOnceKycStarts() {
            assertThat(REGISTERED.identityFieldsEditable()).isTrue();
            assertThat(KYC_REJECTED.identityFieldsEditable()).isTrue();
            assertThat(KYC_PENDING.identityFieldsEditable()).isFalse();
            assertThat(KYC_VERIFIED.identityFieldsEditable()).isFalse();
        }
    }

    @Nested
    class PanFormat {

        @ParameterizedTest
        @ValueSource(strings = {"ABCPV1234K", "abcpv1234k", " ABCPV1234K "})
        void acceptsValidPans(String pan) {
            assertThat(Pan.isValid(pan)).isTrue();
            assertThat(Pan.normalise(pan)).isEqualTo("ABCPV1234K");
        }

        @ParameterizedTest
        @ValueSource(strings = {"ABCP1234K", "ABCPV12345", "1BCPV1234K", "ABCPV1234", "ABCPV-1234K", ""})
        void rejectsMalformedPans(String pan) {
            assertThat(Pan.isValid(pan)).isFalse();
        }
    }

    @Nested
    class AgeEligibility {

        // 28 Nov 2026, 02:00 in India (still 27 Nov in UTC): eligibility follows the Indian calendar
        final Clock clock = Clock.fixed(Instant.parse("2026-11-27T20:30:00Z"), ZoneOffset.UTC);
        final EligibleDateOfBirth.Validator validator = validator(clock);

        @ParameterizedTest
        @CsvSource({
                "2008-11-28,true",   // turns 18 today (India)
                "2008-11-29,false",  // 18 tomorrow
                "1960-11-29,true",   // 65, turns 66 tomorrow
                "1960-11-28,false",  // turns 66 today
                "1990-05-15,true",
                "2030-01-01,false",  // future
                "1990-02-30,false",  // not a date
                "15-05-1990,false"   // wrong format
        })
        void eligibleFrom18Through65(String dob, boolean eligible) {
            assertThat(validator.isValid(dob, null)).isEqualTo(eligible);
        }

        private EligibleDateOfBirth.Validator validator(Clock clock) {
            EligibleDateOfBirth.Validator v = new EligibleDateOfBirth.Validator(clock);
            v.initialize(new EligibleDateOfBirth() {
                public String message() { return ""; }
                public int minAge() { return 18; }
                public int maxAge() { return 65; }
                public Class<?>[] groups() { return new Class<?>[0]; }
                @SuppressWarnings("unchecked")
                public Class<? extends jakarta.validation.Payload>[] payload() { return new Class[0]; }
                public Class<? extends Annotation> annotationType() { return EligibleDateOfBirth.class; }
            });
            return v;
        }
    }
}
