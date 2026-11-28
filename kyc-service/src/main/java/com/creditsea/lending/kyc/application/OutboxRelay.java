package com.creditsea.lending.kyc.application;

import com.creditsea.lending.commons.web.MdcTaskDecorator;
import com.creditsea.lending.commons.web.RequestIds;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.Delivery;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.StatusChange;
import com.creditsea.lending.kyc.infrastructure.persistence.KycRequestRepository;
import com.creditsea.lending.kyc.infrastructure.persistence.OutboxEventRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Delivers outbox events to Customer Service: at least once, in order per customer, with
 * exponential backoff while Customer Service is unavailable. Customer Service de-duplicates by
 * event id, so a redelivery is harmless.
 *
 * <p>Each event is locked with {@code SELECT ... FOR UPDATE SKIP LOCKED} while it is delivered,
 * so several instances can run the relay without delivering the same event twice. The lock is
 * held across the HTTP call, which is bounded by a 2-second timeout.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ATTEMPTS = 15;
    private static final int BATCH = 20;

    private final OutboxEventRepository outbox;
    private final KycRequestRepository requests;
    private final CustomerServiceClient customers;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicBoolean rerun = new AtomicBoolean();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final MdcTaskDecorator mdc = new MdcTaskDecorator();

    public OutboxRelay(OutboxEventRepository outbox, KycRequestRepository requests, CustomerServiceClient customers,
                       TransactionTemplate tx, JsonMapper json, Clock clock) {
        this.outbox = outbox;
        this.requests = requests;
        this.customers = customers;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    /** Asks for a delivery round soon (e.g. right after a decision commits). */
    public void trigger() {
        executor.execute(mdc.decorate(this::drain));
    }

    @Scheduled(fixedDelayString = "${kyc.outbox.poll-interval:1s}", initialDelayString = "5s")
    public void drain() {
        if (!draining.compareAndSet(false, true)) {
            rerun.set(true);   // a round is running; make sure it looks again when done
            return;
        }
        try {
            do {
                rerun.set(false);
                for (int round = 0; round < 10; round++) {
                    List<Long> due = outbox.findDeliverable(clock.instant(), PageRequest.of(0, BATCH));
                    if (due.isEmpty()) {
                        break;
                    }
                    due.forEach(this::deliver);
                }
            } while (rerun.get());
        } catch (DataAccessException e) {
            log.warn("Outbox relay could not reach the database: {}", e.getClass().getSimpleName());
        } finally {
            draining.set(false);
        }
    }

    private void deliver(Long id) {
        tx.executeWithoutResult(status -> outbox.lockPending(id).ifPresent(event -> {
            MDC.put(RequestIds.MDC_KEY, event.getRequestId() == null ? event.getEventId() : event.getRequestId());
            try {
                KycEvents.Payload payload = json.readValue(event.getPayload(), KycEvents.Payload.class);
                StatusChange change = new StatusChange(payload.targetStatus(), payload.reason(), payload.kycRequestId(),
                        event.getEventId(), payload.addressSource(), payload.kycAddress());
                Delivery delivery = customers.updateStatus(event.getAggregateId(), change);
                Instant now = clock.instant();
                switch (delivery) {
                    case DELIVERED -> {
                        event.published(now);
                        if (payload.isTerminal()) {
                            requests.markCustomerNotified(payload.kycRequestId(), now);
                        }
                        log.info("Delivered {} to Customer Service", event.getEventType());
                    }
                    case RETRY -> event.retryLater("Customer Service unavailable", now, MAX_ATTEMPTS);
                    case REFUSED -> {
                        event.dead("Refused by Customer Service");
                        log.error("Outbox event {} refused permanently; parked as DEAD", event.getEventId());
                    }
                }
            } finally {
                MDC.remove(RequestIds.MDC_KEY);
            }
        }));
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
