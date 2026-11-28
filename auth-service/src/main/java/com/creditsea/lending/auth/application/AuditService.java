package com.creditsea.lending.auth.application;

import com.creditsea.lending.auth.domain.method.ClientContext;
import com.creditsea.lending.auth.domain.model.AuthAuditEvent;
import com.creditsea.lending.auth.infrastructure.persistence.AuthAuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * Writes security audit events in their own transaction, so a failure event is recorded even
 * when the surrounding work is rolled back. Never receives OTPs, tokens or raw identity values.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuthAuditEventRepository repository;
    private final Clock clock;

    public AuditService(AuthAuditEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuthAuditEvent.Type type, AuditSubject subject, String reasonCode, ClientContext client) {
        repository.save(new AuthAuditEvent(type, subject.authType(), subject.userId(), subject.identityHash(),
                subject.sessionId(), subject.challengeId(), reasonCode,
                client == null ? null : client.clientIp(), client == null ? null : client.requestId(), clock.instant()));
        log.info("auth audit event={} authType={} reason={}", type, subject.authType(), reasonCode);
    }

    /** Who or what an audit event is about. Any field may be null. */
    public record AuditSubject(String authType, String userId, String identityHash, String sessionId, String challengeId) {

        public static AuditSubject identity(String authType, String identityHash, String challengeId) {
            return new AuditSubject(authType, null, identityHash, null, challengeId);
        }

        public static AuditSubject session(String authType, String userId, String sessionId) {
            return new AuditSubject(authType, userId, null, sessionId, null);
        }
    }
}
