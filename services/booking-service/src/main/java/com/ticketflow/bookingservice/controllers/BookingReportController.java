package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.clients.PaymentClient;
import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CancellationState;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import feign.FeignException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class BookingReportController {
    private static final int BATCH_SIZE = 250;
    private final JdbcClient sql;
    private final PaymentClient payments;
    private final byte[] credential;
    private final String paymentToken;

    public BookingReportController(JdbcClient sql, PaymentClient payments,
            @Value("${TICKETFLOW_REPORT_TOKEN:}") String token,
            @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String paymentToken) {
        this.sql = sql;
        this.payments = payments;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
        this.paymentToken = paymentToken;
    }

    @GetMapping("/internal/reports/events/{eventId}")
    public Report summarize(@PathVariable long eventId, @RequestParam Instant asOf,
            @RequestHeader(value = "X-TicketFlow-Report-Token", defaultValue = "") String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        var counts = countsByStatus(eventId, asOf);
        var gross = BigDecimal.ZERO;
        var refunded = BigDecimal.ZERO;
        // Use existing booking IDs as the join key over the API, including sales made before reporting existed.
        long afterId = 0;
        while (true) {
            var ids = sql.sql("""
                    select id from bookings
                    where event_id = :event and id > :after and payment_attempt_id is not null
                    order by id limit :limit
                    """).param("event", eventId).param("after", afterId).param("limit", BATCH_SIZE)
                    .query(Long.class).list();
            if (ids.isEmpty()) break;
            var batch = paymentTotals(ids);
            gross = gross.add(batch.grossMad());
            refunded = refunded.add(batch.refundedMad());
            if (ids.size() < BATCH_SIZE) break;
            afterId = ids.getLast();
        }
        return new Report(counts, gross, refunded);
    }

    private Map<String, Long> countsByStatus(long eventId, Instant asOf) {
        var counts = new HashMap<String, Long>();
        sql.sql("""
                select cancellation_state,checkout_state,outcome,hold_active,count(*) as amount
                from (
                    select cancellation_state,checkout_state,outcome,expires_at > :at as hold_active
                    from bookings where event_id = :event
                ) report_rows
                group by cancellation_state,checkout_state,outcome,hold_active
                """).param("event", eventId).param("at", asOf.atOffset(ZoneOffset.UTC))
                .query((rs, row) -> {
                    var status = BookingResponse.statusOf(parse(CancellationState.class, rs.getString("cancellation_state")),
                            parse(CheckoutState.class, rs.getString("checkout_state")),
                            parse(Outcome.class, rs.getString("outcome")), rs.getBoolean("hold_active"));
                    counts.merge(status, rs.getLong("amount"), Long::sum);
                    return status;
                }).list();
        return counts;
    }

    private PaymentClient.Totals paymentTotals(java.util.List<Long> ids) {
        try {
            var totals = payments.totals(ids, paymentToken);
            if (totals != null && totals.grossMad() != null && totals.refundedMad() != null) return totals;
        } catch (FeignException | NoFallbackAvailableException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Bilan de paiement indisponible.", unavailable);
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Bilan de paiement indisponible.");
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    public record Report(Map<String, Long> reservationsByStatus, BigDecimal grossMad, BigDecimal refundedMad) {}
}
