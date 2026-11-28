package com.creditsea.lending.auth.application;

import com.creditsea.lending.auth.application.AuditService.AuditSubject;
import com.creditsea.lending.auth.config.AuthProperties;
import com.creditsea.lending.auth.domain.AuthErrorCode;
import com.creditsea.lending.auth.domain.method.ClientContext;
import com.creditsea.lending.auth.domain.model.AuthAuditEvent.Type;
import com.creditsea.lending.auth.domain.model.RefreshToken;
import com.creditsea.lending.auth.domain.model.Session;
import com.creditsea.lending.auth.infrastructure.jwt.AccessTokenCodec;
import com.creditsea.lending.auth.infrastructure.jwt.AccessTokenCodec.IssuedToken;
import com.creditsea.lending.auth.infrastructure.persistence.RefreshTokenRepository;
import com.creditsea.lending.auth.infrastructure.persistence.SessionRepository;
import com.creditsea.lending.commons.crypto.Hashing;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Sessions, refresh-token rotation, logout and token introspection.
 *
 * <p>Refresh tokens are single use. Each refresh marks the presented token as rotated and issues
 * a new one. Presenting a token that was already rotated means it was copied by someone else, so
 * the whole session is revoked (OAuth 2.0 Security BCP, refresh-token reuse detection).
 */
@Service
public class SessionService {

    private static final int REFRESH_TOKEN_BYTES = 32;

    private final SessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final AccessTokenCodec accessTokens;
    private final AuditService audit;
    private final AuthProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SessionService(SessionRepository sessions, RefreshTokenRepository refreshTokens, AccessTokenCodec accessTokens,
                          AuditService audit, AuthProperties properties, TransactionTemplate tx, Clock clock) {
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.audit = audit;
        this.properties = properties;
        this.tx = tx;
        this.clock = clock;
    }

    /** Starts a session for a freshly authenticated identity and issues its first token pair. */
    @Transactional
    public TokenPair start(String userId, String identityId, String authType, ClientContext client) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.refreshTokenTtl());
        Session session = sessions.save(Session.start(userId, identityId, authType, client.deviceId(),
                client.clientIp(), client.userAgent(), now, expiresAt));
        String refreshToken = Hashing.randomToken(REFRESH_TOKEN_BYTES);
        refreshTokens.save(RefreshToken.issue(session.getId(), Hashing.sha256Hex(refreshToken), now, expiresAt));
        IssuedToken access = accessTokens.issue(userId, session.getId(), authType);
        return new TokenPair(userId, session.getId(), access.token(), access.expiresAt(), refreshToken, expiresAt);
    }

    /** Rotates a refresh token. Failures are committed (e.g. session revoked on reuse) before being thrown. */
    public TokenPair refresh(String presentedToken, ClientContext client) {
        RefreshOutcome outcome = tx.execute(status -> rotate(presentedToken));
        if (outcome.failure() != null) {
            audit.record(outcome.failure() == AuthErrorCode.REFRESH_TOKEN_REUSED ? Type.REFRESH_TOKEN_REUSE_DETECTED
                            : Type.REFRESH_TOKEN_REJECTED,
                    AuditSubject.session(null, outcome.userId(), outcome.sessionId()), outcome.reason(), client);
            throw new ApiException(outcome.failure());
        }
        audit.record(Type.TOKEN_REFRESHED, AuditSubject.session(outcome.tokens().authType, outcome.userId(),
                outcome.sessionId()), null, client);
        return outcome.tokens().pair;
    }

    private RefreshOutcome rotate(String presentedToken) {
        Instant now = clock.instant();
        Optional<RefreshToken> found = refreshTokens.findByTokenHashForUpdate(Hashing.sha256Hex(presentedToken));
        if (found.isEmpty()) {
            return RefreshOutcome.failed(AuthErrorCode.REFRESH_TOKEN_INVALID, "UNKNOWN_TOKEN", null, null);
        }
        RefreshToken token = found.get();
        Session session = sessions.findById(token.getSessionId()).orElseThrow();
        if (token.wasRotated()) {
            session.revoke(now, "TOKEN_REUSE");
            refreshTokens.revokeAllForSession(session.getId(), now, "TOKEN_REUSE");
            return RefreshOutcome.failed(AuthErrorCode.REFRESH_TOKEN_REUSED, "ROTATED_TOKEN_PRESENTED",
                    session.getUserId(), session.getId());
        }
        if (!token.isUsableAt(now) || !session.isActiveAt(now)) {
            return RefreshOutcome.failed(AuthErrorCode.REFRESH_TOKEN_INVALID, "EXPIRED_OR_REVOKED",
                    session.getUserId(), session.getId());
        }
        Instant expiresAt = now.plus(properties.refreshTokenTtl());
        String newToken = Hashing.randomToken(REFRESH_TOKEN_BYTES);
        RefreshToken replacement = refreshTokens.save(
                RefreshToken.issue(session.getId(), Hashing.sha256Hex(newToken), now, expiresAt));
        token.rotateTo(replacement.getId(), now);
        session.touch(now, expiresAt);
        IssuedToken access = accessTokens.issue(session.getUserId(), session.getId(), session.getAuthType());
        TokenPair pair = new TokenPair(session.getUserId(), session.getId(), access.token(), access.expiresAt(),
                newToken, expiresAt);
        return new RefreshOutcome(new Rotated(pair, session.getAuthType()), null, null, session.getUserId(), session.getId());
    }

    /**
     * Revokes the caller's session (or all of the user's sessions). Idempotent: logging out an
     * already-ended session succeeds.
     */
    @Transactional
    public int logout(String userId, String sessionId, boolean allSessions, ClientContext client) {
        Instant now = clock.instant();
        Session current = sessions.findById(sessionId)
                .filter(s -> s.getUserId().equals(userId))
                .orElseThrow(() -> new ApiException(AuthErrorCode.SESSION_NOT_FOUND));
        List<Session> toRevoke = allSessions ? sessions.findByUserIdAndRevokedAtIsNull(userId) : List.of(current);
        String reason = allSessions ? "LOGOUT_ALL" : "LOGOUT";
        for (Session session : toRevoke) {
            session.revoke(now, reason);
            refreshTokens.revokeAllForSession(session.getId(), now, reason);
        }
        audit.record(Type.LOGOUT, AuditSubject.session(current.getAuthType(), userId, sessionId), reason, client);
        return toRevoke.size();
    }

    /** Token introspection for the BFF: valid signature and a session that is still active. */
    @Transactional(readOnly = true)
    public Introspection introspect(String token) {
        Instant now = clock.instant();
        return accessTokens.verify(token)
                .flatMap(verified -> sessions.findById(verified.sessionId())
                        .filter(session -> session.isActiveAt(now) && session.getUserId().equals(verified.userId()))
                        .map(session -> new Introspection(true, verified.userId(), verified.sessionId(),
                                verified.authType(), verified.expiresAt())))
                .orElse(Introspection.INACTIVE);
    }

    public record TokenPair(String userId, String sessionId, String accessToken, Instant accessTokenExpiresAt,
                            String refreshToken, Instant refreshTokenExpiresAt) {
    }

    public record Introspection(boolean active, String userId, String sessionId, String authType, Instant expiresAt) {
        static final Introspection INACTIVE = new Introspection(false, null, null, null, null);
    }

    private record Rotated(TokenPair pair, String authType) {
    }

    private record RefreshOutcome(Rotated tokens, ErrorCode failure, String reason, String userId, String sessionId) {
        static RefreshOutcome failed(ErrorCode code, String reason, String userId, String sessionId) {
            return new RefreshOutcome(null, code, reason, userId, sessionId);
        }
    }
}
