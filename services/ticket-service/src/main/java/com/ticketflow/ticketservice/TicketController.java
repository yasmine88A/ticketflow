package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.TicketService.IssueRequest;
import com.ticketflow.ticketservice.TicketService.Issued;
import com.ticketflow.ticketservice.TicketService.TicketView;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class TicketController {
    private final TicketService tickets;
    private final byte[] credential;

    public TicketController(TicketService tickets, @Value("${TICKETFLOW_TICKET_TOKEN:}") String secret) {
        this.tickets = tickets;
        this.credential = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PutMapping("/internal/tickets/bookings/{bookingId}")
    public Issued issue(@PathVariable long bookingId, @Valid @RequestBody IssueRequest request,
                        @RequestHeader(value = "X-TicketFlow-Ticket-Token", defaultValue = "") String token) {
        authorize(bookingId, token);
        return tickets.issue(bookingId, request);
    }

    @PutMapping("/internal/tickets/bookings/{bookingId}/invalidation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void invalidate(@PathVariable long bookingId,
                           @RequestHeader(value = "X-TicketFlow-Ticket-Token", defaultValue = "") String token) {
        authorize(bookingId, token);
        tickets.invalidate(bookingId);
    }

    private void authorize(long bookingId, String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        if (bookingId < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Réservation invalide.");
    }

    @GetMapping("/api/v1/me/tickets")
    public List<TicketView> mine(@RequestParam(required = false) Long bookingId, @AuthenticationPrincipal Jwt jwt) {
        return tickets.mine(jwt.getSubject(), bookingId);
    }

    @GetMapping("/api/v1/me/tickets/{code}")
    public TicketView get(@PathVariable UUID code, @AuthenticationPrincipal Jwt jwt) {
        return tickets.get(jwt.getSubject(), code);
    }
}
