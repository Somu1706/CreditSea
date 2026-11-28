package com.creditsea.lending.auth.application;

import com.creditsea.lending.auth.domain.model.IdentityLockout;
import com.creditsea.lending.auth.domain.otp.OtpPolicy;
import com.creditsea.lending.auth.infrastructure.persistence.IdentityLockoutRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Account lockout after repeated failures. One exhausted OTP (3 wrong guesses) locks only that
 * OTP; {@code lockoutThreshold} exhausted OTPs inside {@code lockoutWindow} lock the identity
 * for {@code lockoutDuration}, during which no OTP is sent or verified for it.
 */
@Service
public class LockoutService {

    private final IdentityLockoutRepository repository;
    private final Clock clock;

    public LockoutService(IdentityLockoutRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Seconds until the identity is unlocked, if it is locked now. */
    @Transactional(readOnly = true)
    public Optional<Long> lockedForSeconds(String identityHash, String authType) {
        Instant now = clock.instant();
        return repository.find(identityHash, authType)
                .filter(lockout -> lockout.isLockedAt(now))
                .map(lockout -> Math.max(1, Duration.between(now, lockout.getLockedUntil()).toSeconds()));
    }

    /**
     * Counts an exhausted challenge. Joins the caller's transaction.
     *
     * @return true if this failure locked the identity
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordExhaustedChallenge(String identityHash, String authType, OtpPolicy policy) {
        Instant now = clock.instant();
        IdentityLockout lockout = repository.findForUpdate(identityHash, authType)
                .orElseGet(() -> createRow(identityHash, authType, now));
        return lockout.recordFailure(now, policy.lockoutThreshold(), policy.lockoutWindow(), policy.lockoutDuration());
    }

    /** Clears failures after a successful sign-in. Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reset(String identityHash, String authType) {
        repository.findForUpdate(identityHash, authType).ifPresent(lockout -> lockout.reset(clock.instant()));
    }

    private IdentityLockout createRow(String identityHash, String authType, Instant now) {
        try {
            return repository.saveAndFlush(new IdentityLockout(identityHash, authType, now));
        } catch (DataIntegrityViolationException concurrentInsert) {
            return repository.findForUpdate(identityHash, authType).orElseThrow();
        }
    }
}
