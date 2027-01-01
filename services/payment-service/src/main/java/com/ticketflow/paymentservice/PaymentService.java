package com.ticketflow.paymentservice;

import com.ticketflow.paymentservice.PaymentSimulator.PaymentStatus;
import com.ticketflow.paymentservice.PaymentSimulator.Scenario;
import com.ticketflow.paymentservice.clients.BookingClient;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PaymentService {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentService.class);
    private final JdbcClient sql;
    private final BookingClient bookings;
    private final PaymentSimulator simulator;
    private final String credential;

    public PaymentService(JdbcClient sql, BookingClient bookings, PaymentSimulator simulator,
                          @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String credential) {
        this.sql = sql;
        this.bookings = bookings;
        this.simulator = simulator;
        this.credential = credential;
    }

    public Submission simulate(long bookingId, String owner, UUID key, Scenario scenario) {
        if (!simulator.enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Simulation désactivée.");
        var previous = byKey(bookingId, owner, key);
        if (previous != null) return replay(previous, scenario);
        if (credential.length() < 32) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Paiement indisponible.");
        var quote = quote(bookingId, owner);
        if ("EXPIRED".equals(quote.status())) {
            throw new ResponseStatusException(HttpStatus.GONE, "La réservation a expiré.");
        }
        if (!"TEMPORARY".equals(quote.status()) || quote.amountMad() == null) {
            // A concurrent request may have settled while we read the booking.
            var raced = byKey(bookingId, owner, key);
            if (raced != null) return replay(raced, scenario);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La réservation ne peut pas être payée maintenant.");
        }

        UUID attemptId = UUID.randomUUID();
        var initial = simulator.authorize(scenario);
        var now = utcNow();
        try {
            sql.sql("""
                    insert into payment_attempts (id,booking_id,owner_subject,request_key,scenario,status,
                        approved_booking_id,amount_mad,created_at,updated_at,retry_at)
                    values (:id,:booking,:owner,:key,:scenario,:status,:approved,:amount,:now,:now,:retry)
                    """).param("id", attemptId).param("booking", bookingId).param("owner", owner).param("key", key)
                    .param("scenario", scenario.name()).param("status", initial.name())
                    .param("approved", initial == PaymentStatus.PROCESSING ? bookingId : null, Types.BIGINT)
                    .param("amount", quote.amountMad()).param("now", now)
                    .param("retry", initial == PaymentStatus.PROCESSING ? now.plusSeconds(5) : null, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        } catch (DuplicateKeyException race) {
            var existing = byKey(bookingId, owner, key);
            if (existing != null) return replay(existing, scenario);
            if (initial == PaymentStatus.PROCESSING && hasApproval(bookingId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Un paiement est déjà en cours ou terminé.");
            }
            throw race;
        }
        return submission(settle(find(attemptId, owner)), true);
    }

    private BookingClient.Quote quote(long id, String owner) {
        try {
            return bookings.quote(id, owner, credential);
        } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof FeignException.NotFound) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Réservation introuvable.");
                }
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Réservation indisponible.");
        }
    }

    private boolean hasApproval(long bookingId) {
        return sql.sql("select count(*) from payment_attempts where approved_booking_id = :id")
                .param("id", bookingId).query(Long.class).single() > 0;
    }

    private Submission replay(Attempt attempt, Scenario scenario) {
        if (attempt.scenario() != scenario) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cette clé correspond à une autre simulation.");
        }
        return submission(settle(attempt), false);
    }

    public Attempt settle(Attempt attempt) {
        if (attempt.status() != PaymentStatus.PROCESSING || !simulator.enabled()) return attempt;
        PaymentStatus decided = PaymentStatus.PROCESSING;
        try {
            var result = bookings.authorize(attempt.bookingId(), attempt.id(), credential,
                    new BookingClient.Authorization(attempt.owner(), attempt.amountMad()));
            if (result != null && result.status() != null) {
                decided = switch (result.status()) {
                    case "CONFIRMED" -> result.confirmedAt() == null ? PaymentStatus.PROCESSING : PaymentStatus.SUCCEEDED;
                    case "EXPIRED" -> PaymentStatus.EXPIRED;
                    case "CONFLICT" -> PaymentStatus.REJECTED;
                    default -> PaymentStatus.PROCESSING;
                };
            }
        } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException unavailable) {
            LOG.debug("Confirmation du paiement à reprendre pour {}", attempt.id());
        }
        var now = utcNow();
        sql.sql("""
                update payment_attempts set status = :status, updated_at = :now, retry_at = :retry
                where id = :id and status = 'PROCESSING'
                """).param("status", decided.name()).param("now", now)
                .param("retry", decided == PaymentStatus.PROCESSING ? now.plusSeconds(5) : null, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", attempt.id()).update();
        return find(attempt.id(), attempt.owner());
    }

    public List<Attempt> due() {
        return sql.sql("""
                select * from payment_attempts where status = 'PROCESSING' and retry_at <= :now
                order by retry_at,id limit 10
                """).param("now", utcNow()).query(PaymentService::readAttempt).list();
    }

    public List<PaymentView> history(long id, String owner) {
        return sql.sql("""
                select * from payment_attempts where booking_id = :id and owner_subject = :owner
                order by created_at desc,id limit 50
                """).param("id", id).param("owner", owner).query(PaymentService::readAttempt).list()
                .stream().map(Attempt::view).toList();
    }

    public Attempt find(UUID id, String owner) {
        return sql.sql("select * from payment_attempts where id = :id and owner_subject = :owner")
                .param("id", id).param("owner", owner).query(PaymentService::readAttempt).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tentative introuvable."));
    }

    private Attempt byKey(long booking, String owner, UUID key) {
        return sql.sql("""
                select * from payment_attempts where booking_id = :booking and owner_subject = :owner and request_key = :key
                """).param("booking", booking).param("owner", owner).param("key", key)
                .query(PaymentService::readAttempt).optional().orElse(null);
    }

    private static Attempt readAttempt(ResultSet rs, int row) throws SQLException {
        return new Attempt(rs.getObject("id", UUID.class), rs.getLong("booking_id"), rs.getString("owner_subject"),
                Scenario.valueOf(rs.getString("scenario")), PaymentStatus.valueOf(rs.getString("status")),
                rs.getBigDecimal("amount_mad"), rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utcNow() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static Submission submission(Attempt attempt, boolean created) {
        HttpStatus status = attempt.status() == PaymentStatus.PROCESSING
                ? HttpStatus.ACCEPTED : (created ? HttpStatus.CREATED : HttpStatus.OK);
        return new Submission(status, attempt.view());
    }

    public record Attempt(UUID id, long bookingId, String owner, Scenario scenario, PaymentStatus status,
                          BigDecimal amountMad, Instant createdAt) {
        PaymentView view() { return new PaymentView(id, bookingId, status, amountMad, createdAt); }
    }

    public record Submission(HttpStatus status, PaymentView payment) {}
    public record PaymentView(UUID id, long bookingId, PaymentStatus status, BigDecimal amountMad, Instant createdAt) {}
}
