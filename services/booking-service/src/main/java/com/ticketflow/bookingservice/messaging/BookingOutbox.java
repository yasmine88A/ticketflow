package com.ticketflow.bookingservice.messaging;

import com.ticketflow.bookingservice.entities.Booking;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class BookingOutbox {
    public static final String TOPIC = "ticketflow.booking.confirmed.v1";
    private final JdbcTemplate jdbc;

    public BookingOutbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordConfirmation(Booking booking) {
        jdbc.update("""
                insert into booking_confirmation_outbox
                (message_id, booking_id, event_id, correlation_id, occurred_at)
                values (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), booking.getId(), booking.getEventId(),
                booking.getOperationId(), booking.getConfirmedAt().atOffset(ZoneOffset.UTC));
    }

    public List<PendingConfirmation> pending() {
        return jdbc.query("""
                select message_id, booking_id, event_id, correlation_id, occurred_at
                from booking_confirmation_outbox
                where published_at is null order by occurred_at, message_id fetch first 10 rows only
                """, (rs, index) -> new PendingConfirmation(rs.getObject("message_id", UUID.class),
                rs.getLong("booking_id"), rs.getLong("event_id"),
                rs.getObject("correlation_id", UUID.class),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant()));
    }

    public void markPublished(UUID id, Instant time) {
        jdbc.update("""
                update booking_confirmation_outbox set published_at = ?
                where message_id = ? and published_at is null
                """, time.atOffset(ZoneOffset.UTC), id);
    }

    public record PendingConfirmation(UUID messageId, long bookingId, long eventId, UUID correlationId,
                                      Instant occurredAt) {
        public ConfirmationMessage message() {
            return new ConfirmationMessage(messageId, "BookingConfirmed", 1, occurredAt.toString(),
                    Long.toString(bookingId), correlationId, new ConfirmationData(eventId));
        }
    }

    public record ConfirmationMessage(UUID id, String type, int schemaVersion, String occurredAt,
                                      String aggregateId, UUID correlationId, ConfirmationData payload) {}
    public record ConfirmationData(long eventId) {}
}
