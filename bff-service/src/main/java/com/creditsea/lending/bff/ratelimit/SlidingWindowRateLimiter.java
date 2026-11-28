package com.creditsea.lending.bff.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Sliding-window-log rate limiter in Redis. Each key is a sorted set of request timestamps; one
 * Lua script trims entries older than the window, counts what remains and admits the request only
 * under the limit, atomically, so concurrent requests cannot overshoot.
 *
 * <p>A fixed window would let 2 × limit requests through around a window boundary (6 OTPs in a
 * second for a "3 per 10 minutes" rule); the sliding log cannot.
 */
@Component
public class SlidingWindowRateLimiter {

    private static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
            local count = redis.call('ZCARD', key)
            if count < limit then
              redis.call('ZADD', key, now, ARGV[4])
              redis.call('PEXPIRE', key, window)
              return {1, limit - count - 1, 0}
            end
            local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
            return {0, 0, tonumber(oldest[2]) + window - now}
            """, List.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public SlidingWindowRateLimiter(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** @throws org.springframework.dao.DataAccessException if Redis is unavailable (the rule decides fail open/closed) */
    public Decision tryAcquire(String key, int limit, Duration window) {
        List<?> result = redis.execute(SCRIPT, List.of(key), String.valueOf(clock.millis()),
                String.valueOf(window.toMillis()), String.valueOf(limit), UUID.randomUUID().toString());
        boolean allowed = ((Number) result.get(0)).longValue() == 1;
        return new Decision(allowed, ((Number) result.get(1)).intValue(),
                Duration.ofMillis(Math.max(0, ((Number) result.get(2)).longValue())));
    }

    public record Decision(boolean allowed, int remaining, Duration retryAfter) {
    }
}
