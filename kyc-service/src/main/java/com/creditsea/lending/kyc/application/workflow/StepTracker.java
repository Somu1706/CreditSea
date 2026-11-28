package com.creditsea.lending.kyc.application.workflow;

import com.creditsea.lending.kyc.domain.model.KycRequestStep;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycRequestStepRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Records step progress for one attempt. Each change commits immediately, so the status API shows
 * a running attempt's progress live (e.g. SEARCH running, attempt 2).
 */
public class StepTracker {

    private final String requestId;
    private final KycRequestStepRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Map<String, String> stepIds = new LinkedHashMap<>();

    public StepTracker(String requestId, KycRequestStepRepository repository, TransactionTemplate tx, Clock clock) {
        this.requestId = requestId;
        this.repository = repository;
        this.tx = tx;
        this.clock = clock;
        repository.findByRequestIdOrderBySeqAsc(requestId).forEach(step -> stepIds.put(step.getStepName(), step.getId()));
    }

    /** Resets every step to PENDING, for a run that restarts an interrupted attempt. */
    public void resetAll() {
        stepIds.keySet().forEach(name -> update(name, KycRequestStep::reset));
    }

    public void start(String step) {
        update(step, s -> s.start(clock.instant()));
    }

    public void attempt(String step) {
        update(step, KycRequestStep::recordAttempt);
    }

    public void succeed(String step) {
        update(step, s -> s.succeed(clock.instant()));
    }

    public void fail(String step, String code, String message) {
        update(step, s -> s.fail(code, message, clock.instant()));
    }

    /** Marks every step still pending as skipped (the attempt ended early). */
    public void skipRemaining() {
        tx.executeWithoutResult(status -> repository.findByRequestIdOrderBySeqAsc(requestId).stream()
                .filter(step -> KycRequestStep.PENDING.equals(step.getStatus()))
                .forEach(KycRequestStep::skip));
    }

    public String stepId(String step) {
        return stepIds.get(step);
    }

    private void update(String step, Consumer<KycRequestStep> change) {
        String id = stepIds.get(step);
        if (id == null) {
            throw new IllegalArgumentException("Unknown step " + step + " for request " + requestId);
        }
        tx.executeWithoutResult(status -> repository.findById(id).ifPresent(change));
    }
}
