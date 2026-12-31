package com.ticketflow.eventservice.services;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class EventChanges {
    private final JdbcClient jdbc;

    public EventChanges(JdbcClient jdbc) { this.jdbc = jdbc; }

    void append(long eventId, String kind, Instant time) {
        jdbc.sql("""
                insert into important_event_changes(event_id, kind, changed_at)
                values (:event, :kind, :time)
                """).param("event", eventId).param("kind", kind)
                .param("time", OffsetDateTime.ofInstant(time, ZoneOffset.UTC)).update();
    }

    public List<Change> since(long eventId, Instant confirmedAt, long after) {
        return jdbc.sql("""
                select id, kind from important_event_changes
                where event_id = :event and id > :after and changed_at >= :confirmed
                order by id limit 20
                """).param("event", eventId).param("after", after)
                .param("confirmed", OffsetDateTime.ofInstant(confirmedAt, ZoneOffset.UTC))
                .query((row, index) -> new Change(row.getLong("id"), row.getString("kind"))).list();
    }

    public record Change(long id, String kind) {}
}
