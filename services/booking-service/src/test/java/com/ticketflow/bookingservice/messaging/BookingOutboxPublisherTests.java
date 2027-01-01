package com.ticketflow.bookingservice.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class BookingOutboxPublisherTests {
    @Test
    @SuppressWarnings("unchecked")
    void retriesWithSameMessageIdentityAndMarksOnlyAfterAcknowledgment() {
        var outbox = mock(BookingOutbox.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        var now = Instant.parse("2026-12-23T10:00:00Z");
        var row = new BookingOutbox.PendingConfirmation(UUID.randomUUID(), 7, 12, UUID.randomUUID(), now);
        when(outbox.pending()).thenReturn(List.of(row));
        when(kafka.send(eq(BookingOutbox.TOPIC), eq("7"), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Broker offline")),
                        CompletableFuture.<SendResult<String, String>>completedFuture(null));
        var publisher = new BookingOutboxPublisher(outbox, kafka, Clock.fixed(now, ZoneOffset.UTC));

        publisher.publishPending();
        verify(outbox, never()).markPublished(any(), any());
        publisher.publishPending();

        verify(outbox).markPublished(row.messageId(), now);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(2)).send(eq(BookingOutbox.TOPIC), eq("7"), payload.capture());
        assertThat(payload.getAllValues()).containsOnly(payload.getValue());
        assertThat(payload.getValue()).contains(row.messageId().toString(), "BookingConfirmed", now.toString());
    }
}
