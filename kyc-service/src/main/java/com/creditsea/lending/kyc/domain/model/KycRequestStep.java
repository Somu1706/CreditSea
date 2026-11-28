package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;

/** One step of an attempt (e.g. SEARCH), with timing, retries and failure reason. */
@Entity
@Table(name = "kyc_request_steps")
public class KycRequestStep {

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";

    @Id
    private String id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private String requestId;

    @Column(name = "step_name", nullable = false, updatable = false)
    private String stepName;

    @Column(nullable = false, updatable = false)
    private int seq;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "error_message")
    private String errorMessage;

    protected KycRequestStep() {
    }

    public static KycRequestStep planned(String requestId, String stepName, int seq) {
        KycRequestStep step = new KycRequestStep();
        step.id = Ids.newId();
        step.requestId = requestId;
        step.stepName = stepName;
        step.seq = seq;
        step.status = PENDING;
        return step;
    }

    public void start(Instant now) {
        status = RUNNING;
        startedAt = now;
        finishedAt = null;
        durationMs = null;
        errorCode = null;
        errorMessage = null;
    }

    public void recordAttempt() {
        attempts++;
    }

    public void succeed(Instant now) {
        finish(SUCCEEDED, now);
        executedAtLeastOnce();
    }

    public void fail(String code, String message, Instant now) {
        finish(FAILED, now);
        executedAtLeastOnce();
        errorCode = code;
        errorMessage = message == null ? null : message.substring(0, Math.min(255, message.length()));
    }

    /** Local steps (matching, decision) make no provider calls but still ran once. */
    private void executedAtLeastOnce() {
        if (attempts == 0) {
            attempts = 1;
        }
    }

    public void skip() {
        status = SKIPPED;
    }

    /** Back to PENDING when an interrupted run is retried from the start. */
    public void reset() {
        status = PENDING;
        attempts = 0;
        startedAt = null;
        finishedAt = null;
        durationMs = null;
        errorCode = null;
        errorMessage = null;
    }

    private void finish(String outcome, Instant now) {
        status = outcome;
        finishedAt = now;
        durationMs = startedAt == null ? null : (int) Duration.between(startedAt, now).toMillis();
    }

    public String getId() {
        return id;
    }

    public String getStepName() {
        return stepName;
    }

    public int getSeq() {
        return seq;
    }

    public String getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Instant getStartedAt() {
        return startedAt;
    }
}
