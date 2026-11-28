package com.creditsea.lending.auth.application.dev;

import com.creditsea.lending.auth.infrastructure.jwt.AccessTokenCodec;
import com.creditsea.lending.auth.infrastructure.persistence.AuthChallengeRepository;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;

/**
 * Time travel for automated tests, which cannot wait five minutes for an OTP or fifteen for an
 * access token to expire. Exists only in the {@code dev} profile and is reachable only by the
 * evaluator client; production builds never activate it.
 */
@Service
@Profile("dev")
public class DevSupportService {

    private final AuthChallengeRepository challenges;
    private final AccessTokenCodec accessTokens;
    private final Clock clock;

    public DevSupportService(AuthChallengeRepository challenges, AccessTokenCodec accessTokens, Clock clock) {
        this.challenges = challenges;
        this.accessTokens = accessTokens;
        this.clock = clock;
    }

    @Transactional
    public void expireChallenge(String challengeId) {
        challenges.findByIdForUpdate(challengeId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "No such challenge."))
                .expireNow(clock.instant());
    }

    /** Re-issues a valid access token, same user and session, with an expiry one minute in the past. */
    public String expiredCopyOf(String accessToken) {
        var token = accessTokens.verify(accessToken)
                .orElseThrow(() -> new ApiException(CommonErrorCode.VALIDATION_FAILED, "Not a valid access token."));
        return accessTokens.issue(token.userId(), token.sessionId(), token.authType(), Duration.ofMinutes(-1)).token();
    }
}
