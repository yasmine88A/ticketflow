package com.ticketflow.bookingservice.services;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.clients.TicketClient;
import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CheckoutResult;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.messaging.BookingOutbox;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CheckoutService {
    private static final Logger LOG = LoggerFactory.getLogger(CheckoutService.class);
    private final BookingRepository bookings;
    private final TransactionTemplate transaction;
    private final EventClient events;
    private final TicketClient tickets;
    private final Clock clock;
    private final BookingOutbox outbox;
    private final String inventoryCredential;
    private final String ticketCredential;

    public CheckoutService(BookingRepository bookings, TransactionTemplate transaction, EventClient events, TicketClient tickets,
            Clock clock, BookingOutbox outbox, @Value("${TICKETFLOW_INVENTORY_TOKEN:}") String inventoryCredential,
            @Value("${TICKETFLOW_TICKET_TOKEN:}") String ticketCredential) {
        this.bookings = bookings;
        this.transaction = transaction;
        this.events = events;
        this.tickets = tickets;
        this.clock = clock;
        this.outbox = outbox;
        this.inventoryCredential = inventoryCredential;
        this.ticketCredential = ticketCredential;
    }

    public Quote quote(long id, String owner) {
        var booking = bookings.findByIdAndOwnerSubject(id, owner).orElseThrow(CheckoutService::notFound);
        return new Quote(BookingResponse.statusOf(booking, clock.instant()), booking.getTotalMad(), booking.getExpiresAt());
    }

    public CheckoutResult authorize(long id, UUID attempt, String owner, BigDecimal amount) {
        var booking = transaction.execute(status -> {
            var row = bookings.findForUpdate(id).orElseThrow(CheckoutService::notFound);
            if (owner == null || !Objects.equals(row.getOwnerSubject(), owner)) throw notFound();
            if (row.getOutcome() != Outcome.HELD || amount == null || row.getTotalMad().compareTo(amount) != 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Le paiement ne correspond pas à cette réservation.");
            }
            if (row.getPaymentAttemptId() == null && !row.cancellationBlocksCheckout()) {
                row.beginCheckout(attempt, clock.instant().plusSeconds(5));
            }
            return row;
        });
        if (!attempt.equals(booking.getPaymentAttemptId())) return new CheckoutResult(CheckoutState.CONFLICT, null, null, null);
        return result(confirm(booking));
    }

    private Booking confirm(Booking booking) {
        if (booking.getCheckoutState() != CheckoutState.PENDING) return booking;
        CheckoutResult decision;
        try {
            decision = events.confirm(booking.getOperationId(), booking.getPaymentAttemptId(), inventoryCredential);
        } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException unavailable) {
            LOG.debug("Confirmation d’inventaire indéterminée pour {}", booking.getId());
            decision = null;
        }

        CheckoutResult received = decision;
        return transaction.execute(status -> {
            var row = bookings.findForUpdate(booking.getId()).orElseThrow();
            if (row.getCheckoutState() == CheckoutState.PENDING) {
                if (received != null && received.status() != null && received.status() != CheckoutState.PENDING
                        && (received.status() != CheckoutState.CONFIRMED || received.confirmedAt() != null)) {
                    row.completeCheckout(received, clock.instant());
                    if (received.status() == CheckoutState.CONFIRMED) outbox.recordConfirmation(row);
                } else {
                    row.retryCheckoutAt(clock.instant().plusSeconds(5));
                }
            }
            return row;
        });
    }

    public void recover(Booking booking) {
        var row = confirm(booking);
        if (row.getCheckoutState() != CheckoutState.CONFIRMED || row.isTicketsIssued() || row.cancellationBlocksCheckout()) return;
        TicketClient.Issued issued = null;
        if (ticketCredential.length() >= 32) {
            try {
                issued = tickets.issue(row.getId(), ticketCredential,
                        new TicketClient.IssueRequest(row.getOwnerSubject(), row.getEventId(), row.getEventName(),
                                row.getTierLabel(), row.getQuantity(), row.getConfirmedAt(),
                                row.getConfirmedEventStart(), row.getConfirmedVenue()));
            } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException unavailable) {
                LOG.debug("Émission des billets à reprendre pour {}", row.getId());
            }
        }

        boolean done = issued != null && issued.count() == row.getQuantity();
        transaction.executeWithoutResult(status -> {
            var latest = bookings.findForUpdate(row.getId()).orElseThrow();
            if (!latest.isTicketsIssued() && !latest.cancellationBlocksCheckout()) {
                if (done) latest.markTicketsIssued();
                else latest.retryCheckoutAt(clock.instant().plusSeconds(5));
            }
        });
    }

    private static CheckoutResult result(Booking booking) {
        return new CheckoutResult(booking.getCheckoutState(), booking.getConfirmedAt(),
                booking.getConfirmedEventStart(), booking.getConfirmedVenue());
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Réservation introuvable.");
    }

    public record Quote(String status, BigDecimal amountMad, Instant expiresAt) {}
}
