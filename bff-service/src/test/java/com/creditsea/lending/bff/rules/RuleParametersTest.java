package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.context.CustomerContextResolver;
import com.creditsea.lending.bff.ratelimit.SlidingWindowRateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Parameter parsing and key normalisation of the rules. */
class RuleParametersTest {

    final JsonMapper json = JsonMapper.builder().build();
    final RateLimitRule rateLimit = new RateLimitRule(mock(SlidingWindowRateLimiter.class));

    @Test
    void parsesRateLimitParams() {
        RateLimitRule.Params params = rateLimit.parse(json.readTree(
                "{\"key\":\"body.mobile\",\"limit\":3,\"windowSeconds\":600,\"failMode\":\"closed\"}"));

        assertThat(params.key()).isEqualTo("body.mobile");
        assertThat(params.limit()).isEqualTo(3);
        assertThat(params.window()).isEqualTo(Duration.ofMinutes(10));
        assertThat(params.failClosed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"key\":\"cookie\",\"limit\":3,\"windowSeconds\":60}",
            "{\"key\":\"body.\",\"limit\":3,\"windowSeconds\":60}",
            "{\"key\":\"ip\",\"limit\":-1,\"windowSeconds\":60}",
            "{\"key\":\"ip\",\"limit\":3}",
            "{\"key\":\"ip\",\"limit\":3,\"windowSeconds\":60,\"failMode\":\"MAYBE\"}"})
    void rejectsInvalidRateLimitParams(String params) {
        assertThatThrownBy(() -> rateLimit.parse(json.readTree(params))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "9876543210, 9876543210",
            "+91 98765 43210, 9876543210",
            "919876543210, 9876543210",
            "98765-43210, 9876543210",
            "Rahul@Example.com, rahul@example.com"})
    void equivalentIdentifiersShareOneBucket(String raw, String normalised) {
        assertThat(RateLimitRule.normalise(raw)).isEqualTo(normalised);
    }

    @Test
    void customerStatusRuleNeedsKnownStatuses() {
        CustomerStatusInRule rule = new CustomerStatusInRule(mock(CustomerContextResolver.class));

        assertThat(rule.parse(json.readTree("{\"allowed\":[\"REGISTERED\",\"KYC_REJECTED\"]}")).allowed())
                .containsExactlyInAnyOrder("REGISTERED", "KYC_REJECTED");
        assertThatThrownBy(() -> rule.parse(json.readTree("{\"allowed\":[]}"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rule.parse(json.readTree("{}"))).isInstanceOf(IllegalArgumentException.class);
    }
}
