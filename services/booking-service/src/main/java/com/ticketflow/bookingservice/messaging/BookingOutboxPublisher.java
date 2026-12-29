package com.ticketflow.bookingservice.messaging;

import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "ticketflow.kafka.enabled", havingValue = "true")
public class BookingOutboxPublisher {
    private static final Logger LOG = LoggerFactory.getLogger(BookingOutboxPublisher.class);
    private final BookingOutbox outbox;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    public BookingOutboxPublisher(BookingOutbox outbox, KafkaTemplate<String, String> kafka, Clock clock) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ticketflow.kafka.outbox.poll-ms:5000}", scheduler = "bookingOutboxScheduler")
    public void publishPending() {
        for (var row : outbox.pending()) {
            try {
                var message = row.message();
                kafka.send(BookingOutbox.TOPIC, message.aggregateId(), json.writeValueAsString(message))
                        .get(6, TimeUnit.SECONDS);
                outbox.markPublished(row.messageId(), clock.instant());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception unavailable) {
                LOG.warn("Publication Kafka à reprendre pour le message {} ({})", row.messageId(),
                        unavailable.getClass().getSimpleName());
                return;
            }
        }
    }
}
