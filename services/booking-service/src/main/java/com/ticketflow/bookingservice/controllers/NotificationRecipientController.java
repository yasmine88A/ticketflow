package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.repositories.BookingRepository;
import com.ticketflow.bookingservice.dto.CancellationState;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class NotificationRecipientController {
    private final BookingRepository bookings;
    private final byte[] credential;

    public NotificationRecipientController(BookingRepository bookings,
            @Value("${TICKETFLOW_NOTIFICATION_TOKEN:}") String token) {
        this.bookings = bookings;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/internal/notifications/bookings/{bookingId}")
    public Recipient recipient(@PathVariable long bookingId,
            @RequestHeader(value = "X-TicketFlow-Notification-Token", defaultValue = "") String token) {
        authorize(token);
        var booking = bookings.findById(bookingId)
                .filter(row -> row.getConfirmedAt() != null && row.getOwnerSubject() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Recipient(booking.getOwnerSubject(), booking.getEventId(), !booking.cancellationBlocksCheckout());
    }

    @GetMapping("/internal/notifications/upcoming")
    List<Upcoming> upcoming(@RequestParam(defaultValue = "0") long after,
            @RequestHeader(value = "X-TicketFlow-Notification-Token", defaultValue = "") String token) {
        authorize(token);
        return bookings.upcomingNotifications(after, Instant.now(), CancellationState.REFUSED, PageRequest.of(0, 25))
                .stream().map(row -> new Upcoming(row.getId(), row.getEventId(), row.getOwnerSubject(),
                        row.getConfirmedEventStart(), row.getConfirmedVenue(), row.getConfirmedAt())).toList();
    }

    private void authorize(String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
    }

    public record Recipient(String ownerSubject, long eventId, boolean active) {}
    public record Upcoming(long bookingId, long eventId, String ownerSubject, Instant startsAt, String venue, Instant confirmedAt) {}
}
