package com.creditsea.lending.customer.application;

import com.creditsea.lending.commons.crypto.Hashing;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.customer.domain.CustomerErrorCode;
import com.creditsea.lending.customer.domain.model.IdempotencyRecord;
import com.creditsea.lending.customer.infrastructure.persistence.IdempotencyRecordRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * Idempotency-Key handling (as in the IETF draft and Stripe's API):
 * <ul>
 *     <li>first request with a key: claimed, executed, and its response stored</li>
 *     <li>same key and same body again: the stored response is replayed, nothing re-executes</li>
 *     <li>same key, different body: rejected ({@code IDEMPOTENCY_KEY_REUSED})</li>
 *     <li>same key while the first is still running: rejected ({@code IDEMPOTENCY_REQUEST_IN_PROGRESS})</li>
 *     <li>if the action fails, the claim is released so the client can retry with the same key</li>
 * </ul>
 * Each step commits on its own, so the claim is visible to concurrent requests immediately.
 */
@Service
public class IdempotencyService {

    static final Duration RETENTION = Duration.ofHours(24);

    private final IdempotencyRecordRepository records;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;

    public IdempotencyService(IdempotencyRecordRepository records, TransactionTemplate tx, JsonMapper json, Clock clock) {
        this.records = records;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    public <T> Outcome<T> execute(String scope, String ownerId, String key, Object request, int successStatus,
                                  Class<T> responseType, Supplier<T> action) {
        String requestHash = Hashing.sha256Hex(json.writeValueAsString(request));
        Claim claim = claim(scope, ownerId, key, requestHash);
        if (claim.replay() != null) {
            IdempotencyRecord stored = claim.replay();
            return new Outcome<>(json.readValue(stored.getResponseBody(), responseType), stored.getResponseStatus(), true);
        }
        T response;
        try {
            response = action.get();
        } catch (RuntimeException e) {
            tx.executeWithoutResult(status -> records.deleteById(claim.recordId()));
            throw e;
        }
        String body = json.writeValueAsString(response);
        tx.executeWithoutResult(status -> records.findById(claim.recordId())
                .ifPresent(record -> record.complete(successStatus, body)));
        return new Outcome<>(response, successStatus, false);
    }

    private Claim claim(String scope, String ownerId, String key, String requestHash) {
        Instant now = clock.instant();
        try {
            return tx.execute(status -> {
                IdempotencyRecord existing = records.find(scope, ownerId, key).orElse(null);
                if (existing != null && existing.isExpiredAt(now)) {
                    records.delete(existing);
                    records.flush();
                    existing = null;
                }
                if (existing == null) {
                    IdempotencyRecord created = records.saveAndFlush(
                            IdempotencyRecord.start(scope, ownerId, key, requestHash, now, now.plus(RETENTION)));
                    return new Claim(created.getId(), null);
                }
                if (!existing.getRequestHash().equals(requestHash)) {
                    throw new ApiException(CustomerErrorCode.IDEMPOTENCY_KEY_REUSED);
                }
                if (!existing.isCompleted()) {
                    throw new ApiException(CustomerErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);
                }
                return new Claim(existing.getId(), existing);
            });
        } catch (DataIntegrityViolationException concurrentClaim) {
            throw new ApiException(CustomerErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);
        }
    }

    /** Housekeeping: expired keys are deleted hourly. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    public void purgeExpired() {
        tx.executeWithoutResult(status -> records.deleteExpired(clock.instant()));
    }

    /** @param replayed true if this response was replayed from an earlier identical request */
    public record Outcome<T>(T response, int status, boolean replayed) {
    }

    private record Claim(String recordId, IdempotencyRecord replay) {
    }
}
