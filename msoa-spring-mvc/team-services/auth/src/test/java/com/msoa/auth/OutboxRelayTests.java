package com.msoa.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class OutboxRelayTests {

    @Test
    @SuppressWarnings("unchecked")
    void publishesPendingEventsAndMarksThemPublished() {
        UserEventOutboxRepository repo = mock(UserEventOutboxRepository.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UserEventOutbox event = new UserEventOutbox("evt-1", "USER_CREATED", "user-1", "{\"eventId\":\"evt-1\"}", "2026-12-28T12:00:00Z");

        when(repo.findTop50ByPublishedAtIsNullOrderByOccurredAtAsc()).thenReturn(List.of(event));
        when(kafka.send(eq("users"), eq("user-1"), any())).thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        new OutboxRelay(repo, kafka, "users").publishPendingEvents();

        assertThat(event.getPublishedAt()).isNotNull();
        verify(kafka).send("users", "user-1", "{\"eventId\":\"evt-1\"}");
        verify(repo).save(event);
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsOnKafkaFailureAndKeepsEventsUnpublishedForRetry() {
        UserEventOutboxRepository repo = mock(UserEventOutboxRepository.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        UserEventOutbox first = new UserEventOutbox("evt-1", "USER_CREATED", "user-1", "{\"eventId\":\"evt-1\"}", "2026-12-28T12:00:00Z");
        UserEventOutbox second = new UserEventOutbox("evt-2", "USER_CREATED", "user-2", "{\"eventId\":\"evt-2\"}", "2026-12-28T12:00:01Z");

        when(repo.findTop50ByPublishedAtIsNullOrderByOccurredAtAsc()).thenReturn(List.of(first, second));
        when(kafka.send(eq("users"), eq("user-1"), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        new OutboxRelay(repo, kafka, "users").publishPendingEvents();

        assertThat(first.getPublishedAt()).isNull();
        assertThat(second.getPublishedAt()).isNull();
        verify(repo, never()).save(any());
        verify(kafka, times(1)).send(eq("users"), any(), any());
    }
}
