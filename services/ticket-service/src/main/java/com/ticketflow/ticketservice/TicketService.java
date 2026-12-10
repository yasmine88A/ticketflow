package com.ticketflow.ticketservice;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TicketService {
    private static final String PROJECTION = """
            select t.code,t.booking_id,t.ordinal,
                   case when g.invalidated_at is not null then 'INVALIDATED' else t.status end as status,
                   t.issued_at,o.event_id,o.event_name,
                   o.tier_label,o.confirmed_at,o.event_starts_at,o.venue
            from tickets t join ticket_orders o on o.booking_id = t.booking_id
            left join ticket_order_guards g on g.booking_id = t.booking_id
            """;
    private final JdbcClient sql;
    private final TransactionTemplate transaction;

    public TicketService(JdbcClient sql, TransactionTemplate transaction) {
        this.sql = sql;
        this.transaction = transaction;
    }

    public Issued issue(long bookingId, IssueRequest incoming) {
        ensureGuard(bookingId);
        return transaction.execute(status -> {
            if (lockGuard(bookingId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Cette réservation a été annulée.");
            }
            var order = existingOrder(bookingId);
            if (order != null) return existing(bookingId, order, incoming);
            return insertOrder(bookingId, incoming);
        });
    }

    private Issued insertOrder(long bookingId, IssueRequest incoming) {
                sql.sql("""
                        insert into ticket_orders (booking_id,owner_subject,event_id,event_name,tier_label,
                            quantity,confirmed_at,event_starts_at,venue)
                        values (:id,:owner,:event,:name,:tier,:quantity,:confirmed,:start,:venue)
                        """).param("id", bookingId).param("owner", incoming.ownerSubject()).param("event", incoming.eventId())
                        .param("name", incoming.eventName()).param("tier", incoming.tierLabel())
                        .param("quantity", incoming.quantity()).param("confirmed", atUtc(incoming.confirmedAt()))
                        .param("start", atUtc(incoming.eventStartsAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("venue", incoming.venue(), Types.VARCHAR).update();
                var issuedAt = OffsetDateTime.now(ZoneOffset.UTC);
                for (int number = 1; number <= incoming.quantity(); number++) {
                    sql.sql("""
                            insert into tickets (booking_id,code,ordinal,status,issued_at)
                            values (:id,:code,:ordinal,'ACTIVE',:issued)
                            """).param("id", bookingId).param("code", UUID.randomUUID())
                            .param("ordinal", number).param("issued", issuedAt).update();
                }
                return new Issued(incoming.quantity());
    }

    public void invalidate(long bookingId) {
        ensureGuard(bookingId);
        transaction.executeWithoutResult(status -> {
            lockGuard(bookingId);
            sql.sql("""
                    update ticket_order_guards set invalidated_at = :now
                    where booking_id = :id and invalidated_at is null
                    """).param("id", bookingId).param("now", OffsetDateTime.now(ZoneOffset.UTC)).update();
        });
    }

    private void ensureGuard(long bookingId) {
        try {
            sql.sql("insert into ticket_order_guards (booking_id) values (:id)").param("id", bookingId).update();
        } catch (DuplicateKeyException existing) {
            // The guard already exists. Insert outside the locking transaction for PostgreSQL.
        }
    }

    private boolean lockGuard(long bookingId) {
        return sql.sql("select invalidated_at from ticket_order_guards where booking_id = :id for update")
                .param("id", bookingId).query((rs, row) -> rs.getObject(1) != null).single();
    }

    private IssueRequest existingOrder(long bookingId) {
        return sql.sql("select * from ticket_orders where booking_id = :id").param("id", bookingId)
                .query((rs, row) -> new IssueRequest(rs.getString("owner_subject"), rs.getLong("event_id"),
                        rs.getString("event_name"), rs.getString("tier_label"), rs.getInt("quantity"),
                        instant(rs, "confirmed_at"), instant(rs, "event_starts_at"), rs.getString("venue")))
                .optional().orElse(null);
    }

    private Issued existing(long bookingId, IssueRequest saved, IssueRequest incoming) {
        if (!saved.equals(incoming)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Le lot de billets ne correspond pas à cette réservation.");
        }
        int count = sql.sql("select count(*) from tickets where booking_id = :id")
                .param("id", bookingId).query(Integer.class).single();
        return new Issued(count);
    }

    public List<TicketView> mine(String owner, Long bookingId) {
        var query = sql.sql(PROJECTION + " where o.owner_subject = :owner "
                + (bookingId == null ? "" : " and o.booking_id = :booking ")
                + " order by t.issued_at desc,t.booking_id desc,t.ordinal limit 200").param("owner", owner);
        if (bookingId != null) query.param("booking", bookingId);
        return query.query(TicketService::readTicket).list();
    }

    public TicketView get(String owner, UUID code) {
        return sql.sql(PROJECTION + " where o.owner_subject = :owner and t.code = :code")
                .param("owner", owner).param("code", code).query(TicketService::readTicket).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Billet introuvable."));
    }

    private static TicketView readTicket(ResultSet rs, int row) throws SQLException {
        return new TicketView(rs.getObject("code", UUID.class), rs.getLong("booking_id"), rs.getInt("ordinal"),
                rs.getString("status"), instant(rs, "issued_at"), rs.getLong("event_id"),
                rs.getString("event_name"), rs.getString("tier_label"), instant(rs, "confirmed_at"),
                instant(rs, "event_starts_at"), rs.getString("venue"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getObject(column, OffsetDateTime.class);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static OffsetDateTime atUtc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    public record IssueRequest(@NotBlank @Size(max = 255) String ownerSubject, @Positive long eventId,
                               @NotBlank @Size(max = 255) String eventName, @NotBlank @Size(max = 100) String tierLabel,
                               @Min(1) @Max(100) int quantity, @NotNull Instant confirmedAt,
                               Instant eventStartsAt, @Size(max = 255) String venue) {}
    public record Issued(int count) {}
    public record TicketView(UUID code, long bookingId, int ordinal, String status, Instant issuedAt,
                             long eventId, String eventName, String tierLabel, Instant confirmedAt,
                             Instant eventStartsAt, String venue) {}
}
