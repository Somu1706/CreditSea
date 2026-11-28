package com.creditsea.lending.kyc.application;

import com.creditsea.lending.commons.web.MdcTaskDecorator;
import com.creditsea.lending.commons.web.RequestIds;
import com.creditsea.lending.kyc.application.workflow.ExchangeRecorder;
import com.creditsea.lending.kyc.application.workflow.KycJob;
import com.creditsea.lending.kyc.application.workflow.KycWorkflow;
import com.creditsea.lending.kyc.application.workflow.KycWorkflowRegistry;
import com.creditsea.lending.kyc.application.workflow.StepTracker;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome;
import com.creditsea.lending.kyc.domain.model.KycRequest;
import com.creditsea.lending.kyc.domain.model.KycTypeConfig;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.CustomerUnavailableException;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycProviderExchangeRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycRequestStepRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRepositories.KycTypeConfigRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRequestRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The asynchronous KYC worker. Attempts are durable rows, so work is never lost:
 * <ul>
 *     <li>right after an attempt is created it is handed to a virtual thread ({@link #trigger})</li>
 *     <li>a poller also picks up anything due, which covers restarts and crashed workers</li>
 *     <li>a worker must <em>claim</em> an attempt with a time-limited lease before running it; the
 *         claim is a conditional UPDATE, so exactly one worker wins even across instances</li>
 *     <li>if Customer Service is briefly unavailable the attempt is rescheduled, not failed</li>
 * </ul>
 */
@Component
public class KycJobRunner {

    private static final Logger log = LoggerFactory.getLogger(KycJobRunner.class);
    private static final int MAX_RUNS = 3;

    private final KycRequestRepository requests;
    private final KycRequestStepRepository steps;
    private final KycProviderExchangeRepository exchanges;
    private final KycTypeConfigRepository configs;
    private final KycWorkflowRegistry workflows;
    private final CustomerServiceClient customers;
    private final KycDecisionRecorder recorder;
    private final OutboxRelay relay;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final Duration lease;
    private final String workerId = "kyc-worker-" + UUID.randomUUID().toString().substring(0, 8);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final MdcTaskDecorator mdc = new MdcTaskDecorator();

    public KycJobRunner(KycRequestRepository requests, KycRequestStepRepository steps,
                        KycProviderExchangeRepository exchanges, KycTypeConfigRepository configs,
                        KycWorkflowRegistry workflows, CustomerServiceClient customers, KycDecisionRecorder recorder,
                        @Lazy OutboxRelay relay, TransactionTemplate tx, JsonMapper json, Clock clock,
                        @Value("${kyc.worker.lease:2m}") Duration lease) {
        this.requests = requests;
        this.steps = steps;
        this.exchanges = exchanges;
        this.configs = configs;
        this.workflows = workflows;
        this.customers = customers;
        this.recorder = recorder;
        this.relay = relay;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.lease = lease;
    }

    /** Runs the attempt soon, on a virtual thread. Safe to call more than once: only one run claims it. */
    public void trigger(String requestId) {
        executor.execute(mdc.decorate(() -> runIfClaimable(requestId)));
    }

    @Scheduled(fixedDelayString = "${kyc.worker.poll-interval:2s}", initialDelayString = "5s")
    public void pollDueAttempts() {
        try {
            requests.findDue(clock.instant(), PageRequest.of(0, 10)).forEach(this::trigger);
        } catch (DataAccessException e) {
            // database briefly unavailable: the next poll retries; no stack trace every interval
            log.warn("KYC poller could not read due attempts: {}", e.getClass().getSimpleName());
        }
    }

    void runIfClaimable(String requestId) {
        Instant now = clock.instant();
        Integer claimed = tx.execute(status -> requests.claim(requestId, workerId, now, now.plus(lease)));
        if (claimed == null || claimed == 0) {
            return;
        }
        KycRequest request = requests.findById(requestId).orElseThrow();
        String previousRequestId = MDC.get(RequestIds.MDC_KEY);
        MDC.put(RequestIds.MDC_KEY, request.getRequestId() == null ? requestId : request.getRequestId());
        MDC.put("kycRequestId", requestId);
        try {
            run(request);
        } finally {
            MDC.remove("kycRequestId");
            if (previousRequestId == null) {
                MDC.remove(RequestIds.MDC_KEY);
            } else {
                MDC.put(RequestIds.MDC_KEY, previousRequestId);
            }
        }
    }

    private void run(KycRequest request) {
        try {
            KycWorkflow workflow = workflows.find(request.getKycType()).orElseThrow(
                    () -> new IllegalStateException("No workflow for " + request.getKycType()));
            KycTypeConfig config = configs.findById(request.getConfigId()).orElseThrow();
            StepTracker tracker = new StepTracker(request.getId(), steps, tx, clock);
            if (request.getRunAttempts() > 1) {
                tracker.resetAll();   // resuming an interrupted attempt: start the steps over
            }
            var identity = customers.identity(request.getCustomerId());
            if (identity.isEmpty()) {
                recorder.record(request.getId(), WorkflowOutcome.failed("CUSTOMER_NOT_FOUND"));
                return;
            }
            KycJob job = new KycJob(request.getId(), request.getProviderCode(), json.readTree(config.getParams()),
                    identity.get(), tracker, new ExchangeRecorder(request.getId(), request.getProviderCode(), exchanges, json, clock));
            recorder.record(request.getId(), workflow.run(job));
        } catch (CustomerUnavailableException e) {
            retryLaterOrFail(request, "CUSTOMER_SERVICE_UNAVAILABLE");
        } catch (RuntimeException e) {
            log.error("KYC attempt run failed unexpectedly", e);
            retryLaterOrFail(request, "PROCESSING_ERROR");
        } finally {
            relay.trigger();
        }
    }

    private void retryLaterOrFail(KycRequest request, String reason) {
        if (request.getRunAttempts() >= MAX_RUNS) {
            recorder.record(request.getId(), WorkflowOutcome.failed(reason));
        } else {
            recorder.reschedule(request.getId(), clock.instant().plusSeconds(10L * request.getRunAttempts()));
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
