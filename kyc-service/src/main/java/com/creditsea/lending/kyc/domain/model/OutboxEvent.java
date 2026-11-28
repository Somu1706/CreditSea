package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.crypto.EncryptedStringConverter;
import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;

/** A pending notification to Customer Service, committed with the change it describes. */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    public static final String PENDING = "PENDING";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String DEAD = "DEAD";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private String eventId;

    @Column(name = "aggregate_type", nullable = false, updatable = false)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, updatable = false)
    private String eventType;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "payload_enc", nullable = false, updatable = false, columnDefinition = "mediumtext")
    private String payload;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "request_id", updatable = false)
    private String requestId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEvent() {
    }

    public static OutboxEvent forCustomer(String customerId, String eventType, String payload, String requestId, Instant now) {
        OutboxEvent event = new OutboxEvent();
        event.eventId = Ids.newId();
        event.aggregateType = "CUSTOMER";
        event.aggregateId = customerId;
        event.eventType = eventType;
        event.payload = payload;
        event.status = PENDING;
        event.nextAttemptAt = now;
        event.requestId = requestId;
        event.createdAt = now;
        return event;
    }

    public void published(Instant now) {
        status = PUBLISHED;
        publishedAt = now;
        lastError = null;
    }

    /** Schedules a retry with exponential backoff (1 s, 2 s, 4 s, ... capped at 5 minutes). */
    public void retryLater(String error, Instant now, int maxAttempts) {
        attempts++;
        lastError = truncate(error);
        if (attempts >= maxAttempts) {
            status = DEAD;
            return;
        }
        long delay = Math.min(300, 1L << Math.min(attempts - 1, 9));
        nextAttemptAt = now.plus(Duration.ofSeconds(delay));
    }

    public void dead(String error) {
        attempts++;
        status = DEAD;
        lastError = truncate(error);
    }

    private static String truncate(String error) {
        return error == null ? null : error.substring(0, Math.min(255, error.length()));
    }

    public Long getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getAggregateId() {
        return aggregateId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public String getStatus() {
        return status;
    }

    public String getRequestId() {
        return requestId;
    }
}
