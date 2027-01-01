package com.ticketflow.bookingservice.services;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.clients.PaymentClient;
import com.ticketflow.bookingservice.clients.TicketClient;
import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CancellationState;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CancellationService {
    private static final Logger LOG = LoggerFactory.getLogger(CancellationService.class);
    private final BookingRepository bookings;
    private final TransactionTemplate transaction;
    private final EventClient events;
    private final TicketClient tickets;
    private final PaymentClient payments;
    private final Clock clock;
    private final boolean enabled;
    private final String inventoryToken;
    private final String ticketToken;
    private final String paymentToken;

    public CancellationService(BookingRepository bookings, TransactionTemplate transaction, EventClient events,
            TicketClient tickets, PaymentClient payments, Clock clock,
            @Value("${ticketflow.cancellation.enabled:false}") boolean enabled,
            @Value("${TICKETFLOW_INVENTORY_TOKEN:}") String inventoryToken,
            @Value("${TICKETFLOW_TICKET_TOKEN:}") String ticketToken,
            @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String paymentToken) {
        this.bookings = bookings;
        this.transaction = transaction;
        this.events = events;
        this.tickets = tickets;
        this.payments = payments;
        this.clock = clock;
        this.enabled = enabled;
        this.inventoryToken = inventoryToken;
        this.ticketToken = ticketToken;
        this.paymentToken = paymentToken;
    }

    public BookingService.Submission request(long id, String owner) {
        var booking = transaction.execute(status -> {
            var row = locked(id);
            if (owner == null || !owner.equals(row.getOwnerSubject())) throw notFound();
            if (row.getCancellationState() != null) return row;
            if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Annulation désactivée.");
            var state = BookingResponse.statusOf(row, clock.instant());
            if ("EXPIRED".equals(state)) throw refused("EXPIRED");
            if (!"TEMPORARY".equals(state) && !"CONFIRMED".equals(state)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "La réservation doit être temporaire ou confirmée. Attendez la fin du paiement s’il est en cours.");
            }
            row.requestCancellation(clock.instant().plusSeconds(5));
            return row;
        });
        if (booking.getCancellationState() == CancellationState.REQUESTED) booking = advance(booking);
        if (booking.getCancellationState() == CancellationState.REFUSED) throw refused(booking.getCancellationRefusal());
        var status = booking.getCancellationState() == CancellationState.CANCELLED ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return new BookingService.Submission(status, BookingResponse.from(booking, clock.instant(), enabled));
    }

    public Booking advance(Booking booking) {
        try {
            return switch (booking.getCancellationState()) {
                case REQUESTED -> authorize(booking);
                case INVALIDATING -> {
                    tickets.invalidate(booking.getId(), ticketToken);
                    yield progress(booking, CancellationState.REFUNDING);
                }
                case REFUNDING -> {
                    var refund = payments.refund(booking.getPaymentAttemptId(), booking.getId(), paymentToken);
                    if (refund == null || refund.amountMad() == null
                            || refund.amountMad().compareTo(booking.getTotalMad()) != 0) yield retry(booking);
                    yield refunded(booking, refund.amountMad());
                }
                case RELEASING -> {
                    events.releaseCancellation(booking.getOperationId(), inventoryToken);
                    yield transition(booking, row -> row.completeCancellation(clock.instant()));
                }
                case CANCELLED, REFUSED -> booking;
            };
        } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException unavailable) {
            LOG.debug("Annulation à reprendre pour la réservation {} ({})", booking.getId(), booking.getCancellationState());
            return retry(booking);
        }
    }

    private Booking authorize(Booking booking) {
        boolean paid = booking.getCheckoutState() == CheckoutState.CONFIRMED;
        var result = events.authorizeCancellation(booking.getOperationId(), paid, inventoryToken);
        if (result == null || result.status() == null) return retry(booking);
        return switch (result.status()) {
            case "AUTHORIZED" -> progress(booking, paid ? CancellationState.INVALIDATING : CancellationState.RELEASING);
            case "EXPIRED", "CUTOFF_PASSED", "CONFLICT" ->
                    transition(booking, row -> row.refuseCancellation(result.status(), clock.instant()));
            default -> retry(booking);
        };
    }

    private Booking refunded(Booking booking, BigDecimal amount) {
        return transition(booking, row -> {
            row.recordRefund(amount);
            row.progressCancellation(CancellationState.RELEASING, clock.instant());
        });
    }

    private Booking progress(Booking booking, CancellationState next) {
        return transition(booking, row -> row.progressCancellation(next, clock.instant()));
    }

    private Booking retry(Booking booking) {
        return transition(booking, row -> row.progressCancellation(row.getCancellationState(), clock.instant().plusSeconds(5)));
    }

    private Booking transition(Booking snapshot, Consumer<Booking> update) {
        return transaction.execute(status -> {
            var row = locked(snapshot.getId());
            // Other workers can finish this phase while the remote request is in flight.
            if (row.getCancellationState() == snapshot.getCancellationState()) update.accept(row);
            return row;
        });
    }

    private Booking locked(long id) {
        return bookings.findForUpdate(id).orElseThrow(CancellationService::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Réservation introuvable.");
    }

    private static ResponseStatusException refused(String reason) {
        return switch (reason) {
            case "EXPIRED" -> new ResponseStatusException(HttpStatus.GONE, "La réservation a déjà expiré.");
            case "CUTOFF_PASSED" -> new ResponseStatusException(HttpStatus.CONFLICT, "Le délai d’annulation de cet événement est dépassé.");
            default -> new ResponseStatusException(HttpStatus.CONFLICT, "L’inventaire ne permet pas cette annulation.");
        };
    }
}
