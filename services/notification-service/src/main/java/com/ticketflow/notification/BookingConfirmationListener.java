package com.ticketflow.notification;

import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile({"demo", "notifications-live"})
class BookingConfirmationListener {
    private static final Logger log = LoggerFactory.getLogger(BookingConfirmationListener.class);
    private static final String TOPIC = "ticketflow.booking.confirmed.v1";

    private final JsonMapper json = JsonMapper.builder().build();
    private final NotificationStore store;

    BookingConfirmationListener(NotificationStore store) {
        this.store = store;
    }

    @KafkaListener(topics = TOPIC)
    void receive(ConsumerRecord<String, String> record) {
        NotificationStore.Confirmation confirmation;
        try {
            var data = json.readTree(record.value());
            String aggregateId = data.path("aggregateId").asText();
            long bookingId = Long.parseLong(aggregateId);
            var eventIdField = data.path("payload").path("eventId");
            long eventId = eventIdField.asLong();
            var version = data.path("schemaVersion");
            if (!"BookingConfirmed".equals(data.path("type").asText()) || !version.isIntegralNumber()
                    || !"1".equals(version.asText()) || bookingId <= 0 || !aggregateId.equals(record.key())
                    || !eventIdField.isIntegralNumber() || eventId <= 0) {
                throw new IllegalArgumentException("Enveloppe BookingConfirmed v1 invalide.");
            }
            confirmation = new NotificationStore.Confirmation(UUID.fromString(data.path("id").asText()),
                    bookingId, eventId, UUID.fromString(data.path("correlationId").asText()),
                    Instant.parse(data.path("occurredAt").asText()));
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("Enveloppe BookingConfirmed v1 invalide.");
        }
        if (!store.enqueue(confirmation)) {
            log.info("Confirmation Kafka déjà enregistrée {}", confirmation.id());
        }
    }

    @Bean
    CommonErrorHandler notificationKafkaErrors(KafkaTemplate<String, String> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, failure) -> new TopicPartition(TOPIC + ".DLT", record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}
