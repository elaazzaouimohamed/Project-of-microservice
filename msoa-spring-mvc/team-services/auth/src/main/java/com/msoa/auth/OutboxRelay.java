package com.msoa.auth;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publishes pending Auth domain events from user_event_outbox to Kafka (Lab 8 Dashboard feed).
 * Enabled only when auth.kafka.enabled=true.
 */
@Component
@ConditionalOnProperty(name = "auth.kafka.enabled", havingValue = "true")
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final UserEventOutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public OutboxRelay(
            UserEventOutboxRepository outbox,
            KafkaTemplate<String, String> kafka,
            @Value("${auth.kafka.topic:users}") String topic) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${auth.kafka.relay-delay-ms:5000}")
    public void publishPendingEvents() {
        List<UserEventOutbox> pending = outbox.findTop50ByPublishedAtIsNullOrderByOccurredAtAsc();
        for (UserEventOutbox event : pending) {
            try {
                kafka.send(topic, event.getUserId(), event.getPayload()).get(5, TimeUnit.SECONDS);
                event.markPublished();
                outbox.save(event);
                log.debug("Published {} event {} to topic {}", event.getEventType(), event.getEventId(), topic);
            } catch (Exception e) {
                log.warn("Failed to publish outbox event {} to Kafka topic {}: {}",
                        event.getEventId(), topic, e.getMessage());
                break; // Preserve ordering per relay pass; retry next tick.
            }
        }
    }
}
