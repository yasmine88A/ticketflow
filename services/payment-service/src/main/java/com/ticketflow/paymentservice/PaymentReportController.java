package com.ticketflow.paymentservice;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class PaymentReportController {
    private final JdbcClient sql;
    private final byte[] credential;

    public PaymentReportController(JdbcClient sql, @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String token) {
        this.sql = sql;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/internal/payments/summary")
    public Totals summarize(@RequestBody List<Long> bookingIds,
                            @RequestHeader(value = "X-TicketFlow-Payment-Token", defaultValue = "") String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        if (bookingIds.isEmpty() || bookingIds.size() > 250 || bookingIds.stream().anyMatch(id -> id == null || id < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Lot de réservations invalide.");
        }
        return sql.sql("""
                select coalesce(sum(p.amount_mad),0) as gross, coalesce(sum(r.amount_mad),0) as refunded
                from payment_attempts p left join simulated_refunds r on r.payment_attempt_id = p.id
                where p.approved_booking_id in (:ids) and p.status = 'SUCCEEDED'
                """).param("ids", bookingIds)
                .query((rs, row) -> new Totals(rs.getBigDecimal("gross"), rs.getBigDecimal("refunded"))).single();
    }

    public record Totals(BigDecimal grossMad, BigDecimal refundedMad) {}
}
