package com.ticketflow.bookingservice.services;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.dto.HoldDecision;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BookingService {
    private static final Logger LOG = LoggerFactory.getLogger(BookingService.class);
    private final EventClient events;
    private final BookingRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration holdDuration;
    private final String credential;
    private final boolean cancellationEnabled;

    public BookingService(EventClient events, BookingRepository repository, TransactionTemplate transaction,
                          Clock clock, @Value("${ticketflow.booking.hold-duration:PT10M}") Duration holdDuration,
                          @Value("${TICKETFLOW_INVENTORY_TOKEN:}") String credential,
                          @Value("${ticketflow.cancellation.enabled:false}") boolean cancellationEnabled) {
        this.events = events;
        this.repository = repository;
        this.transaction = transaction;
        this.clock = clock;
        this.holdDuration = holdDuration;
        this.credential = credential;
        this.cancellationEnabled = cancellationEnabled;
        if (holdDuration.compareTo(Duration.ofSeconds(1)) < 0 || holdDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("La durée de réservation doit être comprise entre 1 seconde et 1 heure.");
        }
    }

    public Submission create(CreateBookingRequest request, String owner, UUID key) {
        requireOwner(owner);
        if (key == null || request.eventId() == null || request.eventId() < 1 || request.tierId() == null
                || request.tierId() < 1 || request.quantity() == null || request.quantity() < 1 || request.quantity() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Événement, catégorie, quantité et clé de demande obligatoires.");
        }
        if (credential.length() < 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Le service de réservation est indisponible.");
        }

        var existing = repository.findByOwnerSubjectAndIdempotencyKey(owner, key);
        if (existing.isPresent()) return submit(existing.get(), request, false);

        Booking created;
        try {
            var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            // Commit the intent before crossing the service boundary.
            created = repository.saveAndFlush(new Booking(request, owner, key, now.plus(holdDuration), now.plusSeconds(5)));
        } catch (DataIntegrityViolationException race) {
            // The unique index arbitrates concurrent attempts with the same owner and key.
            var previous = repository.findByOwnerSubjectAndIdempotencyKey(owner, key).orElseThrow(() -> race);
            return submit(previous, request, false);
        }
        return submit(created, request, true);
    }

    private Submission submit(Booking booking, CreateBookingRequest request, boolean created) {
        if (!booking.matches(request)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cette clé de réservation correspond à une autre demande.");
        }
        Booking resolved = resolve(booking);
        Outcome outcome = resolved.getOutcome();
        if (resolved.cancellationBlocksCheckout()) {
            return new Submission(HttpStatus.OK, response(resolved));
        }
        if (outcome == Outcome.PENDING) return new Submission(HttpStatus.ACCEPTED, response(resolved));
        if (resolved.getCheckoutState() == CheckoutState.CONFIRMED) return new Submission(HttpStatus.OK, response(resolved));
        if (resolved.getCheckoutState() == CheckoutState.PENDING) return new Submission(HttpStatus.ACCEPTED, response(resolved));
        if (resolved.getCheckoutState() == CheckoutState.EXPIRED) throw rejected(Outcome.EXPIRED);
        if (resolved.getCheckoutState() == CheckoutState.CONFLICT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Confirmation de la réservation indisponible.");
        }
        if (outcome == Outcome.HELD && resolved.getExpiresAt().isAfter(clock.instant())) {
            return new Submission(created ? HttpStatus.CREATED : HttpStatus.OK, response(resolved));
        }
        throw rejected(outcome);
    }

    public Booking resolve(Booking booking) {
        if (booking.getOutcome() != Outcome.PENDING) return booking;
        HoldDecision decision;
        try {
            decision = events.hold(booking.getOperationId(), credential, booking.holdRequest());
        } catch (FeignException | NoFallbackAvailableException | CallNotPermittedException failure) {
            // An interrupted call cannot tell us whether Event committed the hold.
            LOG.debug("Résultat d’inventaire indéterminé pour la réservation {}", booking.getId());
            decision = null;
        }

        HoldDecision result = decision;
        return transaction.execute(status -> {
            Booking latest = repository.findForUpdate(booking.getId()).orElseThrow();
            if (latest.getOutcome() == Outcome.PENDING) {
                if (isValid(result, latest)) latest.apply(result);
                else latest.retryAt(clock.instant().plusSeconds(5));
            }
            return latest;
        });
    }

    private static boolean isValid(HoldDecision result, Booking booking) {
        if (result == null || result.outcome() == null || result.outcome() == Outcome.PENDING) return false;
        if (result.outcome() != Outcome.HELD) return true;

        return result.eventName() != null && result.tierLabel() != null
                && result.unitPriceMad() != null && result.unitPriceMad().signum() >= 0
                && result.totalMad() != null && result.totalMad().compareTo(
                        result.unitPriceMad().multiply(BigDecimal.valueOf(booking.getQuantity()))) == 0
                && result.expiresAt() != null && !result.expiresAt().isAfter(booking.holdRequest().requestedUntil());
    }

    private static ResponseStatusException rejected(Outcome outcome) {
        return switch (outcome) {
            case NOT_FOUND -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable ou dépublié.");
            case SOLD_OUT -> new ResponseStatusException(HttpStatus.CONFLICT, "Complet pour la quantité demandée.");
            case SALES_CLOSED -> new ResponseStatusException(HttpStatus.CONFLICT, "Les réservations ne sont pas ouvertes.");
            case UNKNOWN_TIER -> new ResponseStatusException(HttpStatus.CONFLICT, "Cette catégorie n’est plus proposée.");
            case ORDER_LIMIT -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La limite de places par commande est dépassée.");
            case EXPIRED, HELD -> new ResponseStatusException(HttpStatus.GONE, "Cette demande de réservation a expiré.");
            case PENDING -> throw new IllegalStateException("Décision d’inventaire en cours.");
        };
    }

    public List<Booking> getMine(String ownerSubject) {
        requireOwner(ownerSubject);
        return repository.findByOwnerSubjectOrderByIdDesc(ownerSubject);
    }

    public Booking getMine(Long id, String ownerSubject) {
        requireOwner(ownerSubject);
        return repository.findByIdAndOwnerSubject(id, ownerSubject)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Réservation introuvable"));
    }

    public BookingResponse response(Booking booking) {
        return BookingResponse.from(booking, clock.instant(), cancellationEnabled);
    }

    private static void requireOwner(String subject) {
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Connexion requise");
        }
    }

    public record Submission(HttpStatus status, BookingResponse booking) {}
}
