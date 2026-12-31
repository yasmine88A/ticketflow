package com.ticketflow.eventservice.services;

import com.ticketflow.eventservice.dto.*;
import com.ticketflow.eventservice.dto.HoldDecision.Outcome;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.repositories.EventRepository;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryService {
    private final EventRepository events;
    private final JdbcClient sql;
    private final Clock clock;
    private final Duration cancellationCutoff;

    public InventoryService(EventRepository events, JdbcClient sql, Clock clock,
            @Value("${ticketflow.cancellation.cutoff-before-start:PT0S}") Duration cancellationCutoff) {
        if (cancellationCutoff.isNegative()) throw new IllegalArgumentException("Délai d’annulation négatif.");
        this.events = events;
        this.sql = sql;
        this.clock = clock;
        this.cancellationCutoff = cancellationCutoff;
    }

    @Transactional
    public HoldDecision hold(UUID operation, HoldRequest request) {
        // Serialize allocation and catalogue mutations for this event, across instances.
        Event event = events.findForUpdate(request.eventId()).orElse(null);
        if (event == null) return HoldDecision.reject(Outcome.NOT_FOUND);

        var existing = sql.sql("select * from inventory_holds where operation_id = :id")
                .param("id", operation).query((rs, row) -> new StoredHold(
                        new HoldRequest(rs.getLong("event_id"), rs.getLong("tier_id"), rs.getInt("quantity"),
                                rs.getObject("requested_until", OffsetDateTime.class).toInstant()),
                        new HoldDecision(Outcome.valueOf(rs.getString("outcome")), rs.getString("event_name"),
                                rs.getString("tier_label"), rs.getBigDecimal("unit_price"),
                                rs.getBigDecimal("total_price"), toInstant(rs.getObject("expires_at", OffsetDateTime.class)))))
                .optional();
        if (existing.isPresent()) {
            if (!existing.get().request().equals(request)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La demande interne ne correspond pas à son identifiant.");
            }
            return existing.get().decision();
        }

        // Read time after lock acquisition. Expired holds are excluded from the sum, with
        // no counter to increment later. A repeated read or restart cannot restore twice.
        Instant now = clock.instant();
        HoldDecision decision = decide(event, request, now);
        sql.sql("""
                insert into inventory_holds (operation_id,event_id,tier_id,quantity,requested_until,
                    expires_at,outcome,event_name,tier_label,unit_price,total_price)
                values (:id,:event,:tier,:quantity,:until,:expires,:outcome,:name,:label,:price,:total)
                """).param("id", operation).param("event", event.getId()).param("tier", request.tierId())
                .param("quantity", request.quantity()).param("until", atUtc(request.requestedUntil()))
                .param("expires", atUtc(decision.expiresAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("outcome", decision.outcome().name()).param("name", decision.eventName(), Types.VARCHAR)
                .param("label", decision.tierLabel(), Types.VARCHAR).param("price", decision.unitPriceMad(), Types.NUMERIC)
                .param("total", decision.totalMad(), Types.NUMERIC).update();
        return decision;
    }

    private HoldDecision decide(Event event, HoldRequest request, Instant now) {
        if (event.getStatus() != EventStatus.PUBLISHED) return HoldDecision.reject(Outcome.NOT_FOUND);
        if (!request.requestedUntil().isAfter(now)) return HoldDecision.reject(Outcome.EXPIRED);
        if (!salesOpen(event, now)) return HoldDecision.reject(Outcome.SALES_CLOSED);
        var tier = offers(event, now).stream().filter(item -> item.id() == request.tierId()).findFirst().orElse(null);
        if (tier == null) return HoldDecision.reject(Outcome.UNKNOWN_TIER);
        if (request.quantity() > tier.maxPerOrder()) return HoldDecision.reject(Outcome.ORDER_LIMIT);
        if (request.quantity() > tier.available()) return HoldDecision.reject(Outcome.SOLD_OUT);

        Instant start = event.getStartsAt().toInstant();
        Instant deadline = request.requestedUntil().isBefore(start) ? request.requestedUntil() : start;
        return new HoldDecision(Outcome.HELD, event.getName(), tier.label(), tier.unitPriceMad(),
                tier.unitPriceMad().multiply(BigDecimal.valueOf(request.quantity())), deadline);
    }

    public List<TicketOffer> offers(Event event, Instant now) {
        long room = event.getCapacity() == null ? 0 : event.getCapacity() - activeQuantity(event.getId(), now);
        boolean open = salesOpen(event, now);
        return sql.sql("""
                select t.id,t.label,t.unit_price,t.capacity,t.max_per_order,coalesce(sum(h.quantity),0) as held
                from ticket_tiers t left join inventory_holds h on h.tier_id = t.id and h.event_id = t.event_id
                    and h.outcome = 'HELD' and h.released_at is null
                    and (h.confirmed_at is not null or h.expires_at > :now)
                where t.event_id = :event
                group by t.id,t.label,t.unit_price,t.capacity,t.max_per_order order by t.id
                """).param("event", event.getId()).param("now", atUtc(now))
                .query((rs, row) -> new TicketOffer(rs.getLong("id"), rs.getString("label"),
                        rs.getBigDecimal("unit_price"), rs.getInt("capacity"), rs.getInt("max_per_order"),
                        open ? (int) Math.max(0, Math.min(room, rs.getInt("capacity") - rs.getLong("held"))) : 0))
                .list();
    }

    public long activeQuantity(long event, Instant now) {
        return sql.sql("""
                select coalesce(sum(quantity),0) from inventory_holds
                where event_id = :event and outcome = 'HELD' and released_at is null
                    and (confirmed_at is not null or expires_at > :now)
                """).param("event", event).param("now", atUtc(now)).query(Long.class).single();
    }

    public Stock summary(Event event, Instant now) {
        var quantities = sql.sql("""
                select coalesce(sum(case when confirmed_at is null then quantity else 0 end),0) as blocked,
                       coalesce(sum(case when confirmed_at is not null then quantity else 0 end),0) as confirmed
                from inventory_holds
                where event_id = :event and outcome = 'HELD' and released_at is null
                    and (confirmed_at is not null or expires_at > :now)
                """).param("event", event.getId()).param("now", atUtc(now))
                .query((rs, row) -> new ActiveStock(rs.getLong("blocked"), rs.getLong("confirmed"))).single();
        long available = offers(event, now).stream().mapToLong(TicketOffer::available).sum();
        return new Stock(event.getCapacity(), available, quantities.blocked(), quantities.confirmed());
    }

    private record ActiveStock(long blocked, long confirmed) {}
    public record Stock(Integer capacity, long available, long blocked, long confirmed) {}

    @Transactional
    public Confirmation confirm(UUID operation, UUID paymentId) {
        var eventId = eventFor(operation);
        if (eventId.isEmpty()) return new Confirmation("EXPIRED", null, null, null);
        // Same lock as allocation and catalogue changes. Compare the deadline after taking it.
        var event = events.findForUpdate(eventId.get()).orElseThrow();
        var hold = storedAllocation(operation);
        if (hold.paymentId() != null) {
            return hold.paymentId().equals(paymentId) ? confirmed(event, hold.confirmedAt())
                    : new Confirmation("CONFLICT", null, null, null);
        }
        if (hold.cancellationAuthorized()) return new Confirmation("CONFLICT", null, null, null);
        var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (!"HELD".equals(hold.outcome()) || !hold.expiresAt().isAfter(now)) {
            return new Confirmation("EXPIRED", null, null, null);
        }
        sql.sql("""
                update inventory_holds set confirmed_payment_id = :payment, confirmed_at = :now
                where operation_id = :operation
                """).param("payment", paymentId).param("now", atUtc(now)).param("operation", operation).update();
        return confirmed(event, now);
    }

    private static Confirmation confirmed(Event event, Instant confirmedAt) {
        return new Confirmation("CONFIRMED", confirmedAt, event.getStartsAt().toInstant(), event.getVenue(),
                event.getAttendanceNotes());
    }

    public record Confirmation(String status, Instant confirmedAt, Instant eventStartsAt, String venue, String attendanceNotes) {
        Confirmation(String status, Instant confirmedAt, Instant eventStartsAt, String venue) {
            this(status, confirmedAt, eventStartsAt, venue, null);
        }
    }

    @Transactional
    public CancellationDecision authorizeCancellation(UUID operation, boolean paid) {
        var eventId = eventFor(operation);
        if (eventId.isEmpty()) return new CancellationDecision("CONFLICT");
        var event = events.findForUpdate(eventId.get()).orElseThrow();
        var hold = storedAllocation(operation);
        if (!"HELD".equals(hold.outcome()) || paid != (hold.paymentId() != null)) {
            return new CancellationDecision("CONFLICT");
        }
        if (hold.cancellationAuthorized()) return new CancellationDecision("AUTHORIZED");
        Instant now = clock.instant();
        if (!event.getStartsAt().toInstant().minus(cancellationCutoff).isAfter(now)) {
            return new CancellationDecision("CUTOFF_PASSED");
        }
        if (!paid && !hold.expiresAt().isAfter(now)) return new CancellationDecision("EXPIRED");
        sql.sql("update inventory_holds set cancellation_authorized_at = :now where operation_id = :operation")
                .param("now", atUtc(now)).param("operation", operation).update();
        return new CancellationDecision("AUTHORIZED");
    }

    @Transactional
    public void releaseCancellation(UUID operation) {
        var eventId = eventFor(operation).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Blocage introuvable."));
        events.findForUpdate(eventId).orElseThrow();
        if (!storedAllocation(operation).cancellationAuthorized()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Annulation non autorisée.");
        }
        sql.sql("""
                update inventory_holds set released_at = :now
                where operation_id = :operation and released_at is null
                """).param("now", atUtc(clock.instant())).param("operation", operation).update();
    }

    private java.util.Optional<Long> eventFor(UUID operation) {
        return sql.sql("select event_id from inventory_holds where operation_id = :operation")
                .param("operation", operation).query(Long.class).optional();
    }

    private Allocation storedAllocation(UUID operation) {
        return sql.sql("""
                select outcome, expires_at, confirmed_payment_id, confirmed_at, cancellation_authorized_at
                from inventory_holds where operation_id = :operation
                """).param("operation", operation).query((rs, row) -> new Allocation(
                rs.getString("outcome"), toInstant(rs.getObject("expires_at", OffsetDateTime.class)),
                rs.getObject("confirmed_payment_id", UUID.class), toInstant(rs.getObject("confirmed_at", OffsetDateTime.class)),
                rs.getObject("cancellation_authorized_at", OffsetDateTime.class) != null)).single();
    }

    public record CancellationDecision(String status) {}

    private record Allocation(String outcome, Instant expiresAt, UUID paymentId, Instant confirmedAt,
                              boolean cancellationAuthorized) {}

    public void replaceTiers(long event, List<TierInput> tiers) {
        sql.sql("delete from ticket_tiers where event_id = :event").param("event", event).update();
        for (TierInput tier : tiers) {
            sql.sql("""
                    insert into ticket_tiers (event_id,label,unit_price,capacity,max_per_order)
                    values (:event,:label,:price,:capacity,:max)
                    """).param("event", event).param("label", tier.label().trim()).param("price", tier.unitPriceMad())
                    .param("capacity", tier.capacity().intValueExact()).param("max", tier.maxPerOrder().intValueExact()).update();
        }
    }

    public static boolean salesOpen(Event event, Instant now) {
        return event.getStatus() == EventStatus.PUBLISHED && event.getCapacity() != null
                && event.getStartsAt() != null && event.getStartsAt().toInstant().isAfter(now);
    }

    private static OffsetDateTime atUtc(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static Instant toInstant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private record StoredHold(HoldRequest request, HoldDecision decision) {}
}
