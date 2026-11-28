package com.creditsea.lending.bff.rules;

import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.envelope.GatewayException;
import com.creditsea.lending.bff.gateway.GatewayExchange;
import com.creditsea.lending.bff.ratelimit.SlidingWindowRateLimiter;
import com.creditsea.lending.commons.crypto.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code RATE_LIMIT}: at most {@code limit} requests per {@code windowSeconds} per key.
 *
 * <p>Params: {@code {"key": "ip" | "user" | "customer" | "body.<field>", "limit": 3, "windowSeconds": 600,
 * "failMode": "OPEN" | "CLOSED"}}. {@code body.mobile} limits per mobile number, as the OTP rule
 * needs; values are normalised (so "+91 98765 43210" and "9876543210" share a bucket) and hashed,
 * so no raw identifier is stored in Redis. {@code failMode} decides what happens if Redis is down:
 * CLOSED refuses (OTP: SMS costs money), OPEN lets the request through (reads).
 */
@Component
public class RateLimitRule implements RouteRule<RateLimitRule.Params> {

    public static final String TYPE = "RATE_LIMIT";
    private static final Logger log = LoggerFactory.getLogger(RateLimitRule.class);

    private final SlidingWindowRateLimiter limiter;

    public RateLimitRule(SlidingWindowRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Set<Phase> phases() {
        return Set.of(Phase.PRE);
    }

    @Override
    public Params parse(JsonNode params) {
        String key = params.path("key").asString("");
        if (!(key.equals("ip") || key.equals("user") || key.equals("customer")
                || (key.startsWith("body.") && key.length() > 5))) {
            throw new IllegalArgumentException("key must be ip, user, customer or body.<field>");
        }
        int limit = params.path("limit").asInt(0);
        long window = params.path("windowSeconds").asLong(0);
        if (limit < 1 || window < 1) {
            throw new IllegalArgumentException("limit and windowSeconds must be positive");
        }
        String failMode = params.path("failMode").asString("OPEN").toUpperCase(Locale.ROOT);
        if (!failMode.equals("OPEN") && !failMode.equals("CLOSED")) {
            throw new IllegalArgumentException("failMode must be OPEN or CLOSED");
        }
        return new Params(key, limit, Duration.ofSeconds(window), failMode.equals("CLOSED"));
    }

    @Override
    public void apply(GatewayExchange exchange, Params params) {
        String value = keyValue(exchange, params.key());
        String redisKey = "bff:rl:" + exchange.route().key() + ":" + params.key() + ":" + Hashing.sha256Hex(value);
        SlidingWindowRateLimiter.Decision decision;
        try {
            decision = limiter.tryAcquire(redisKey, params.limit(), params.window());
        } catch (DataAccessException e) {
            log.warn("Rate limiter unavailable for {} (fail {}): {}", exchange.route().key(),
                    params.failClosed() ? "closed" : "open", e.getClass().getSimpleName());
            if (params.failClosed()) {
                throw GatewayException.of(BffErrorCode.RATE_LIMITER_UNAVAILABLE);
            }
            return;
        }
        if (!decision.allowed()) {
            long retryAfter = Math.max(1, (decision.retryAfter().toMillis() + 999) / 1000);
            throw new GatewayException(BffErrorCode.RATE_LIMITED.httpStatus(), BffErrorCode.RATE_LIMITED.code(),
                    BffErrorCode.RATE_LIMITED.defaultMessage(), null,
                    Map.of("retryAfterSeconds", retryAfter, "limit", params.limit(), "windowSeconds", params.window().toSeconds()),
                    Map.of("Retry-After", String.valueOf(retryAfter)));
        }
    }

    private static String keyValue(GatewayExchange exchange, String key) {
        return switch (key) {
            case "ip" -> exchange.clientIp();
            case "user" -> exchange.principal().map(p -> p.userId()).orElse("ip:" + exchange.clientIp());
            case "customer" -> exchange.principal().isPresent()
                    ? exchange.customer().map(c -> c.customerId()).orElse("user:" + exchange.principal().get().userId())
                    : "ip:" + exchange.clientIp();
            default -> {
                JsonNode body = exchange.jsonBody();
                JsonNode field = body == null ? null : body.path(key.substring(5));
                yield normalise(field == null || field.isMissingNode() || field.isNull() ? "" : field.asString(""));
            }
        };
    }

    /** Case and punctuation do not create a new bucket; for phone-like values only the last 10 digits count. */
    static String normalise(String value) {
        String cleaned = value.replaceAll("[^A-Za-z0-9@.]", "").toLowerCase(Locale.ROOT);
        if (cleaned.matches("\\d{10,}")) {
            return cleaned.substring(cleaned.length() - 10);
        }
        return cleaned;
    }

    public record Params(String key, int limit, Duration window, boolean failClosed) {
    }
}
