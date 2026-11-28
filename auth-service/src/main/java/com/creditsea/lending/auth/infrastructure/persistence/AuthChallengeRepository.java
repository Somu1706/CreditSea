package com.creditsea.lending.auth.infrastructure.persistence;

import com.creditsea.lending.auth.domain.model.AuthChallenge;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface AuthChallengeRepository extends JpaRepository<AuthChallenge, String> {

    /** Row lock, so concurrent guesses against one OTP are counted one after another. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from AuthChallenge c where c.id = :id")
    Optional<AuthChallenge> findByIdForUpdate(@Param("id") String id);

    /** Invalidates older pending OTPs when a new one is issued: only the latest OTP works. */
    @Modifying
    @Query("""
            update AuthChallenge c set c.status = com.creditsea.lending.auth.domain.model.AuthChallenge.Status.SUPERSEDED,
                   c.updatedAt = :now
            where c.identityHash = :identityHash and c.authType = :authType
              and c.status = com.creditsea.lending.auth.domain.model.AuthChallenge.Status.PENDING""")
    int supersedePending(@Param("identityHash") String identityHash, @Param("authType") String authType,
                         @Param("now") Instant now);

    /** Fallback cooldown check used when Redis is unavailable. */
    boolean existsByIdentityHashAndAuthTypeAndCreatedAtAfter(String identityHash, String authType, Instant after);
}
