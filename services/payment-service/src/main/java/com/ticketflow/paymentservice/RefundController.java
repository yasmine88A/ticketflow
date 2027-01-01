package com.ticketflow.paymentservice;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RefundController {
    private final JdbcClient sql;
    private final TransactionTemplate transaction;
    private final PaymentSimulator simulator;
    private final byte[] credential;

    public RefundController(JdbcClient sql, TransactionTemplate transaction, PaymentSimulator simulator,
                            @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String token) {
        this.sql = sql;
        this.transaction = transaction;
        this.simulator = simulator;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @PutMapping("/internal/payments/attempts/{attemptId}/refunds/{bookingId}")
    public Refund refund(@PathVariable UUID attemptId, @PathVariable long bookingId,
                         @RequestHeader(value = "X-TicketFlow-Payment-Token", defaultValue = "") String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        if (!simulator.enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Remboursement simulé désactivé.");
        return transaction.execute(status -> {
            var attempt = sql.sql("""
                    select status,amount_mad from payment_attempts where id = :id and booking_id = :booking for update
                    """).param("id", attemptId).param("booking", bookingId)
                    .query((rs, row) -> new Original(rs.getString("status"), rs.getBigDecimal("amount_mad")))
                    .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paiement introuvable."));
            if (!"SUCCEEDED".equals(attempt.status())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Le paiement n’est pas encore rapproché.");
            }
            var existing = sql.sql("select amount_mad from simulated_refunds where payment_attempt_id = :id")
                    .param("id", attemptId).query(BigDecimal.class).optional();
            if (existing.isPresent()) return new Refund(existing.get());
            sql.sql("""
                    insert into simulated_refunds (payment_attempt_id,booking_id,amount_mad,refunded_at)
                    values (:id,:booking,:amount,:now)
                    """).param("id", attemptId).param("booking", bookingId).param("amount", attempt.amountMad())
                    .param("now", OffsetDateTime.now(ZoneOffset.UTC)).update();
            return new Refund(attempt.amountMad());
        });
    }

    private record Original(String status, BigDecimal amountMad) {}
    public record Refund(BigDecimal amountMad) {}
}
