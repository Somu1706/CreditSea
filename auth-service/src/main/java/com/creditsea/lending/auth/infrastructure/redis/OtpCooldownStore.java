package com.creditsea.lending.auth.infrastructure.redis;

import com.creditsea.lending.auth.infrastructure.persistence.AuthChallengeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.OptionalLong;

/**
 * Resend cooldown: at most one OTP per identity per cooldown period.
 *
 * <p>Uses Redis {@code SET key NX EX ttl}, which is atomic, so two simultaneous requests cannot
 * both get through. If Redis is unavailable the check falls back to the database (was a challenge
 * created within the cooldown?), so an outage does not turn into unlimited SMS sends.
 *
 * <p>Key: {@code auth:otp:cooldown:<authType>:<identityHash>}; the hash, never the mobile number.
 */
@Component
public class OtpCooldownStore {

    private static final Logger log = LoggerFactory.getLogger(OtpCooldownStore.class);

    private final StringRedisTemplate redis;
    private final AuthChallengeRepository challenges;
    private final Clock clock;

    public OtpCooldownStore(StringRedisTemplate redis, AuthChallengeRepository challenges, Clock clock) {
        this.redis = redis;
        this.challenges = challenges;
        this.clock = clock;
    }

    /**
     * Tries to start a cooldown.
     *
     * @return empty if the caller may send now; otherwise the seconds left to wait
     */
    public OptionalLong tryAcquire(String authType, String identityHash, Duration cooldown) {
        String key = key(authType, identityHash);
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(key, "1", cooldown);
            if (Boolean.TRUE.equals(acquired)) {
                return OptionalLong.empty();
            }
            Long ttl = redis.getExpire(key);
            return OptionalLong.of(ttl == null || ttl < 1 ? 1 : ttl);
        } catch (DataAccessException e) {
            log.warn("Redis unavailable for OTP cooldown, using database fallback: {}", e.getClass().getSimpleName());
            boolean recent = challenges.existsByIdentityHashAndAuthTypeAndCreatedAtAfter(
                    identityHash, authType, clock.instant().minus(cooldown));
            return recent ? OptionalLong.of(cooldown.toSeconds()) : OptionalLong.empty();
        }
    }

    /** Lifts the cooldown, e.g. when delivery failed and the user should be able to retry at once. */
    public void release(String authType, String identityHash) {
        try {
            redis.delete(key(authType, identityHash));
        } catch (DataAccessException e) {
            log.warn("Could not release OTP cooldown: {}", e.getClass().getSimpleName());
        }
    }

    static String key(String authType, String identityHash) {
        return "auth:otp:cooldown:" + authType + ":" + identityHash;
    }
}
