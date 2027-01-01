package com.ticketflow.notification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class NotificationStore {
    private final JdbcTemplate jdbc;

    NotificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean enqueue(Confirmation event) {
        var now = timestamp(Instant.now());
        try {
            jdbc.update("""
                    insert into booking_confirmation_notification
                        (event_message_id, booking_id, event_id, correlation_id, occurred_at,
                         status, attempts, next_attempt_at, updated_at)
                    values (?, ?, ?, ?, ?, 'PENDING', 0, ?, ?)
                    """, event.id(), event.bookingId(), event.eventId(), event.correlationId(),
                    timestamp(event.occurredAt()), now, now);
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    boolean confirmationsEnabled(String owner) {
        return jdbc.query("select confirmations_enabled from notification_preferences where owner_subject = ?",
                (row, number) -> row.getBoolean(1), owner).stream().findFirst().orElse(false);
    }

    void updatePreferences(String owner, boolean enabled) {
        String update = "update notification_preferences set confirmations_enabled = ? where owner_subject = ?";
        if (jdbc.update(update, enabled, owner) == 0) {
            try {
                jdbc.update("insert into notification_preferences (owner_subject, confirmations_enabled) values (?, ?)",
                        owner, enabled);
            } catch (DuplicateKeyException concurrentInsert) {
                jdbc.update(update, enabled, owner);
            }
        }
    }

    List<UUID> due(Instant now) {
        return jdbc.query("""
                select event_message_id from booking_confirmation_notification
                where status = 'PENDING' and next_attempt_at <= ?
                order by next_attempt_at, event_message_id limit 10
                """, (row, number) -> row.getObject(1, UUID.class), timestamp(now));
    }

    Optional<Job> lock(UUID id, Instant now) {
        return jdbc.query("""
                select booking_id, event_id, owner_subject, attempts from booking_confirmation_notification
                where event_message_id = ? and status = 'PENDING' and next_attempt_at <= ?
                for update
                """, (row, number) -> new Job(row.getLong(1), row.getLong(2), row.getString(3), row.getInt(4)),
                id, timestamp(now)).stream().findFirst();
    }

    void record(UUID id, String owner, Status status, int attempts, Instant nextAttemptAt,
            Instant now, String failureCode) {
        jdbc.update("""
                update booking_confirmation_notification set owner_subject = ?, status = ?, attempts = ?,
                    next_attempt_at = ?, updated_at = ?, failure_code = ? where event_message_id = ?
                """, owner, status.name(), attempts, timestamp(nextAttemptAt), timestamp(now), failureCode, id);
    }

    List<Notice> history(String owner) {
        return jdbc.query("""
                select * from (
                    select event_message_id as id, booking_id, status, attempts, updated_at,
                           'CONFIRMATION' as kind, 'IN_APP' as channel, '' as message
                    from booking_confirmation_notification where owner_subject = ?
                    union all
                    select id, booking_id, status, attempts, updated_at, kind, channel, message
                    from notification_delivery where owner_subject = ?
                ) as history order by updated_at desc, booking_id desc limit 50
                """, NotificationStore::notice, owner, owner);
    }

    private static Notice notice(ResultSet row, int number) throws SQLException {
        return new Notice(row.getObject(1, UUID.class), row.getLong(2), Status.valueOf(row.getString(3)), row.getInt(4),
                row.getObject(5, OffsetDateTime.class).toInstant(), row.getString(6), row.getString(7), row.getString(8));
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    record Confirmation(UUID id, long bookingId, long eventId, UUID correlationId, Instant occurredAt) {}
    record Job(long bookingId, long eventId, String owner, int attempts) {}
    record Notice(UUID id, long bookingId, Status status, int attempts, Instant updatedAt,
                  String kind, String channel, String message) {}
    enum Status { PENDING, SIMULATED, DELIVERED, SKIPPED, FAILED }
}
