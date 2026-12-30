package com.msoa.auth;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Transactional outbox table for publishing Auth domain events to Kafka (Lab 8).
 */
@Entity
@Table(name = "user_event_outbox", indexes = @Index(name = "idx_outbox_published_at", columnList = "published_at"))
public class UserEventOutbox {

    @Id
    @Column(name = "event_id", length = 64)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "user_id", nullable = false, length = 128)
    private String userId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "occurred_at", nullable = false)
    private String occurredAt;

    @Column(name = "published_at")
    private String publishedAt;

    protected UserEventOutbox() {}

    public UserEventOutbox(String eventId, String eventType, String userId, String payload, String occurredAt) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.userId = userId;
        this.payload = payload;
        this.occurredAt = occurredAt;
    }

    public void markPublished() {
        this.publishedAt = Instant.now().toString();
    }

    public String getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getUserId() { return userId; }
    public String getPayload() { return payload; }
    public String getOccurredAt() { return occurredAt; }
    public String getPublishedAt() { return publishedAt; }
}
