package com.creditsea.lending.kyc.application.workflow;

import com.creditsea.lending.kyc.infrastructure.provider.ProviderException;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderResponse;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Calls a KYC provider with the protections every workflow needs:
 * <ul>
 *     <li><b>retry with exponential backoff and jitter</b>, only for transient failures (timeout, 5xx,
 *         unreachable) and only for read operations, which CKYC search and download are</li>
 *     <li><b>circuit breaker</b> per provider: when most recent calls fail, further calls fail
 *         fast for a while instead of piling up behind a dead registry</li>
 *     <li><b>audit</b>: every attempt, failed or not, is written to the provider exchange log</li>
 * </ul>
 * Retry and breaker settings come from the KYC type's configuration row.
 */
@Component
public class ResilientProviderCaller {

    private static final Logger log = LoggerFactory.getLogger(ResilientProviderCaller.class);

    private final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();

    /**
     * @param requestPayload what is sent, for the audit log (encrypted at rest)
     * @param maskedFields   PII-free fields for the audit summary
     */
    public Result call(KycJob job, String step, String operation, String requestPayload, Map<String, Object> maskedFields,
                       Supplier<ProviderResponse> invocation) {
        RetryPolicy retry = RetryPolicy.from(job.params().path("retry"));
        CircuitBreaker breaker = breaker(job.providerCode(), job.params().path("circuitBreaker"));
        String lastFailure = "REGISTRY_ERROR";
        for (int attempt = 1; attempt <= retry.maxAttempts(); attempt++) {
            job.steps().attempt(step);
            try {
                ProviderResponse response = breaker.executeSupplier(invocation);
                job.exchanges().record(job.steps().stepId(step), operation, attempt, requestPayload, response.rawBody(),
                        response.httpStatus(), "SUCCESS", response.latencyMs(), maskedFields);
                return Result.ok(response.body());
            } catch (CallNotPermittedException open) {
                job.exchanges().record(job.steps().stepId(step), operation, attempt, requestPayload, null, null,
                        "CIRCUIT_OPEN", 0, maskedFields);
                log.warn("{} skipped: circuit breaker for {} is open", operation, job.providerCode());
                return Result.failure("REGISTRY_UNAVAILABLE");
            } catch (ProviderException e) {
                job.exchanges().record(job.steps().stepId(step), operation, attempt, requestPayload, e.responseBody(),
                        e.httpStatus(), e.kind().name(), e.latencyMs(), maskedFields);
                if (!e.kind().isTransient()) {
                    log.warn("{} refused by provider with {}", operation, e.httpStatus());
                    return Result.failure("REGISTRY_REJECTED");
                }
                lastFailure = e.kind() == ProviderException.Kind.TIMEOUT ? "REGISTRY_TIMEOUT" : "REGISTRY_ERROR";
                log.warn("{} attempt {}/{} failed: {}", operation, attempt, retry.maxAttempts(), e.kind());
                if (attempt < retry.maxAttempts()) {
                    sleep(retry.delayBefore(attempt + 1));
                }
            }
        }
        return Result.failure(lastFailure);
    }

    private CircuitBreaker breaker(String providerCode, JsonNode settings) {
        return breakers.circuitBreaker(providerCode, () -> CircuitBreakerConfig.custom()
                .failureRateThreshold((float) settings.path("failureRateThreshold").asDouble(75))
                .slidingWindowSize(settings.path("slidingWindowSize").asInt(20))
                .minimumNumberOfCalls(settings.path("minimumNumberOfCalls").asInt(10))
                .waitDurationInOpenState(Duration.ofSeconds(settings.path("openStateSeconds").asLong(15)))
                .permittedNumberOfCallsInHalfOpenState(2)
                // only provider outages count; a 4xx is our problem, not the registry's health
                .recordException(e -> e instanceof ProviderException p && p.kind().isTransient())
                .build());
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Successful body, or the reason code for a failure. */
    public record Result(JsonNode body, String failureReason) {
        static Result ok(JsonNode body) {
            return new Result(body, null);
        }

        static Result failure(String reason) {
            return new Result(null, reason);
        }

        public boolean succeeded() {
            return failureReason == null;
        }
    }

    /** Exponential backoff with jitter: initialDelay × multiplier^(n−2) + random(0..jitter). */
    record RetryPolicy(int maxAttempts, long initialDelayMs, double multiplier, long jitterMs) {

        static RetryPolicy from(JsonNode node) {
            return new RetryPolicy(Math.max(1, node.path("maxAttempts").asInt(3)),
                    node.path("initialDelayMs").asLong(300), node.path("multiplier").asDouble(2.0),
                    node.path("jitterMs").asLong(100));
        }

        Duration delayBefore(int attempt) {
            double base = initialDelayMs * Math.pow(multiplier, attempt - 2);
            long jitter = jitterMs <= 0 ? 0 : ThreadLocalRandom.current().nextLong(jitterMs + 1);
            return Duration.ofMillis((long) base + jitter);
        }
    }
}
