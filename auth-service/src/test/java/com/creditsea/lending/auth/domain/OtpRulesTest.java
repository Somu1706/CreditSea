package com.creditsea.lending.auth.domain;

import com.creditsea.lending.auth.config.AuthProperties;
import com.creditsea.lending.auth.domain.method.mobile.MobileNumber;
import com.creditsea.lending.auth.domain.model.AuthChallenge;
import com.creditsea.lending.auth.domain.model.IdentityLockout;
import com.creditsea.lending.auth.domain.otp.OtpGenerator;
import com.creditsea.lending.auth.domain.otp.OtpHasher;
import com.creditsea.lending.auth.domain.otp.OtpPolicy;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The OTP rules: format, hashing, expiry, attempt limit and lockout. */
class OtpRulesTest {

    static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

    @Nested
    class MobileNumbers {

        @ParameterizedTest
        @ValueSource(strings = {"9876543210", "+91 98765 43210", "+919876543210", "919876543210", "09876543210", "98765-43210"})
        void acceptsCommonFormatsAndNormalises(String input) {
            assertThat(MobileNumber.parse(input)).hasValueSatisfying(m -> assertThat(m.value()).isEqualTo("9876543210"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"5876543210", "987654321", "98765432101", "abcdefghij", ""})
        void rejectsInvalidNumbers(String input) {
            assertThat(MobileNumber.parse(input)).isEmpty();
        }

        @Test
        void neverPrintsTheFullNumber() {
            assertThat(MobileNumber.parse("9876543210").orElseThrow().toString()).isEqualTo("XXXXXX3210");
        }
    }

    @Nested
    class Generation {

        @Test
        void producesSixDigitCodesWithLeadingZerosAndVariety() {
            OtpGenerator generator = new OtpGenerator();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 2_000; i++) {
                String otp = generator.generate(6);
                assertThat(otp).matches("[0-9]{6}");
                seen.add(otp);
            }
            assertThat(seen).hasSizeGreaterThan(1_900);
        }
    }

    @Nested
    class Hashing {

        final OtpHasher hasher = new OtpHasher(new AuthProperties(
                Base64.getEncoder().encodeToString("pepper-pepper-pepper-pepper-32by".getBytes()),
                "iss", "aud", Duration.ofMinutes(15), Duration.ofDays(30), null));

        @Test
        void storesNoTraceOfTheCodeAndBindsItToTheChallenge() {
            String hash = hasher.hash("challenge-1", "123456");

            assertThat(hash).hasSize(64).doesNotContain("123456");
            assertThat(hasher.matches("challenge-1", "123456", hash)).isTrue();
            assertThat(hasher.matches("challenge-1", "123457", hash)).isFalse();
            assertThat(hasher.matches("challenge-2", "123456", hash)).as("replay on another challenge").isFalse();
        }
    }

    @Nested
    class Policy {

        @Test
        void readsParamsAndFallsBackToAssignmentDefaults() {
            JsonMapper json = JsonMapper.builder().build();
            OtpPolicy policy = OtpPolicy.from(json.readTree("{\"ttlSeconds\": 120, \"maxAttempts\": 5}"));

            assertThat(policy.ttl()).isEqualTo(Duration.ofMinutes(2));
            assertThat(policy.maxAttempts()).isEqualTo(5);
            assertThat(policy.otpLength()).isEqualTo(6);
            assertThat(policy.resendCooldown()).isEqualTo(Duration.ofSeconds(30));
        }
    }

    @Nested
    class Challenges {

        AuthChallenge challenge() {
            return AuthChallenge.create("c1", "MOBILE_OTP", "MOBILE", "hash", "secret", 3, NOW.plusSeconds(300), null, null);
        }

        @Test
        void locksAfterTheThirdWrongGuess() {
            AuthChallenge challenge = challenge();

            assertThat(challenge.recordFailedAttempt()).isFalse();
            assertThat(challenge.remainingAttempts()).isEqualTo(2);
            assertThat(challenge.recordFailedAttempt()).isFalse();
            assertThat(challenge.recordFailedAttempt()).isTrue();
            assertThat(challenge.getStatus()).isEqualTo(AuthChallenge.Status.EXHAUSTED);
            assertThat(challenge.isPending()).isFalse();
        }

        @Test
        void expiresExactlyAtItsDeadline() {
            AuthChallenge challenge = challenge();

            assertThat(challenge.isExpiredAt(NOW.plusSeconds(299))).isFalse();
            assertThat(challenge.isExpiredAt(NOW.plusSeconds(300))).isTrue();
        }

        @Test
        void isSingleUse() {
            AuthChallenge challenge = challenge();
            challenge.markVerified(NOW);

            assertThat(challenge.isPending()).isFalse();
            assertThat(challenge.getStatus()).isEqualTo(AuthChallenge.Status.VERIFIED);
        }
    }

    @Nested
    class Lockout {

        final Duration window = Duration.ofHours(1);
        final Duration lock = Duration.ofMinutes(30);

        @Test
        void locksWhenThresholdIsReachedInsideTheWindow() {
            IdentityLockout lockout = new IdentityLockout("hash", "MOBILE_OTP", NOW);

            assertThat(lockout.recordFailure(NOW, 2, window, lock)).isFalse();
            assertThat(lockout.recordFailure(NOW.plusSeconds(60), 2, window, lock)).isTrue();
            assertThat(lockout.isLockedAt(NOW.plusSeconds(61))).isTrue();
            assertThat(lockout.isLockedAt(NOW.plusSeconds(60).plus(lock))).isFalse();
        }

        @Test
        void failuresOutsideTheWindowDoNotAccumulate() {
            IdentityLockout lockout = new IdentityLockout("hash", "MOBILE_OTP", NOW);

            lockout.recordFailure(NOW, 2, window, lock);
            assertThat(lockout.recordFailure(NOW.plus(window).plusSeconds(1), 2, window, lock)).isFalse();
        }

        @Test
        void successfulSignInResetsTheCounter() {
            IdentityLockout lockout = new IdentityLockout("hash", "MOBILE_OTP", NOW);
            lockout.recordFailure(NOW, 2, window, lock);
            lockout.reset(NOW);

            assertThat(lockout.recordFailure(NOW.plusSeconds(1), 2, window, lock)).isFalse();
        }
    }
}
