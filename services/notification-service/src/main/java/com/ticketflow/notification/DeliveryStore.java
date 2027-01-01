package com.ticketflow.notification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class DeliveryStore {
    enum Kind { CONFIRMATION, REMINDER, CHANGE }
    enum Channel { IN_APP, EMAIL }
    enum Status { PENDING, SIMULATED, DELIVERED, SKIPPED, FAILED }

    private final JdbcTemplate jdbc;

    DeliveryStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    List<Preference> preferences(String owner) {
        return jdbc.query("""
                select kind, channel, enabled from notification_channel_preference where owner_subject = ?
                """, (r, n) -> new Preference(Kind.valueOf(r.getString(1)), Channel.valueOf(r.getString(2)), r.getBoolean(3)), owner);
    }

    boolean enabled(String owner, Kind kind, Channel channel) {
        return jdbc.query("""
                select enabled from notification_channel_preference where owner_subject = ? and kind = ? and channel = ?
                """, (r, n) -> r.getBoolean(1), owner, kind.name(), channel.name()).stream().findFirst().orElse(false);
    }

    void savePreferences(String owner, List<Preference> preferences, String verifiedEmail) {
        jdbc.update("delete from notification_channel_preference where owner_subject = ?", owner);
        for (Preference preference : preferences) {
            jdbc.update("insert into notification_channel_preference values (?, ?, ?, ?)", owner,
                    preference.kind().name(), preference.channel().name(), preference.enabled());
        }
        jdbc.update("delete from notification_email_address where owner_subject = ?", owner);
        if (verifiedEmail != null && preferences.stream().anyMatch(p -> p.channel() == Channel.EMAIL && p.enabled())) {
            jdbc.update("insert into notification_email_address values (?, ?)", owner, verifiedEmail);
        }
    }

    String address(String owner) {
        return jdbc.query("select email from notification_email_address where owner_subject = ?",
                (r, n) -> r.getString(1), owner).stream().findFirst().orElse(null);
    }

    Optional<Watch> watch(long bookingId) {
        return jdbc.query("""
                select event_status, starts_at, venue, last_event_change_id from notification_watch where booking_id = ? for update
                """, (r, n) -> new Watch(r.getString(1), instant(r, 2), r.getString(3), r.getLong(4)),
                bookingId).stream().findFirst();
    }

    void observe(long bookingId, Watch watch, boolean existing) {
        if (existing) {
            jdbc.update("update notification_watch set event_status = ?, starts_at = ?, venue = ?, last_event_change_id = ? where booking_id = ?",
                    watch.status(), time(watch.startsAt()), watch.venue(), watch.lastChangeId(), bookingId);
        } else {
            jdbc.update("""
                    insert into notification_watch (event_status, starts_at, venue, revision, last_event_change_id, booking_id)
                    values (?, ?, ?, 0, ?, ?)
                    """, watch.status(), time(watch.startsAt()), watch.venue(), watch.lastChangeId(), bookingId);
        }
    }

    void enqueue(String suffix, long bookingId, long eventId, String owner, Kind kind, Channel channel,
                 String message, Instant expectedStart) {
        String key = kind + ":" + channel + ":" + bookingId + ":" + suffix;
        var now = time(Instant.now());
        jdbc.update("""
                insert into notification_delivery
                    (id, dedupe_key, booking_id, event_id, owner_subject, kind, channel, message, expected_start,
                     status, attempts, next_attempt_at, updated_at)
                select ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?
                where not exists (select 1 from notification_delivery where dedupe_key = ?)
                """, UUID.randomUUID(), key, bookingId, eventId, owner, kind.name(), channel.name(), message,
                expectedStart == null ? null : time(expectedStart), now, now, key);
    }

    List<UUID> due(Instant now) {
        return jdbc.query("""
                select id from notification_delivery where status = 'PENDING' and next_attempt_at <= ?
                order by next_attempt_at, id limit 20
                """, (r, n) -> r.getObject(1, UUID.class), time(now));
    }

    Optional<Job> lock(UUID id, Instant now) {
        return jdbc.query("""
                select booking_id, event_id, owner_subject, kind, channel, message, attempts, expected_start
                from notification_delivery where id = ? and status = 'PENDING' and next_attempt_at <= ? for update
                """, (r, n) -> new Job(r.getLong(1), r.getLong(2), r.getString(3), Kind.valueOf(r.getString(4)),
                Channel.valueOf(r.getString(5)), r.getString(6), r.getInt(7),
                r.getObject(8, OffsetDateTime.class) == null ? null : instant(r, 8)), id, time(now)).stream().findFirst();
    }

    void finish(UUID id, Status status, int attempts, Instant next) {
        jdbc.update("update notification_delivery set status = ?, attempts = ?, next_attempt_at = ?, updated_at = ? where id = ?",
                status.name(), attempts, time(next), time(Instant.now()), id);
    }

    static OffsetDateTime time(Instant when) { return when.atOffset(ZoneOffset.UTC); }
    static Instant instant(ResultSet row, int column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    record Watch(String status, Instant startsAt, String venue, long lastChangeId) {}
    record Preference(Kind kind, Channel channel, Boolean enabled) {}
    record Job(long bookingId, long eventId, String owner, Kind kind, Channel channel, String message, int attempts,
               Instant expectedStart) {}
}
