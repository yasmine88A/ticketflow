package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.repositories.EventRepository;
import com.ticketflow.eventservice.services.EventChanges;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class EventNoticeController {
    private final EventRepository events;
    private final EventChanges changes;
    private final byte[] credential;

    EventNoticeController(EventRepository events, EventChanges changes, @Value("${TICKETFLOW_NOTIFICATION_TOKEN:}") String token) {
        this.events = events;
        this.changes = changes;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/internal/notifications/events/{id}")
    Schedule schedule(@PathVariable long id,
            @RequestHeader(value = "X-TicketFlow-Notification-Token", defaultValue = "") String token) {
        authorize(token);
        var event = events.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Schedule(event.getStatus().name(), event.getStartsAt() == null ? null : event.getStartsAt().toInstant(),
                event.getVenue());
    }

    @GetMapping("/internal/notifications/events/{id}/changes")
    List<EventChanges.Change> changes(@PathVariable long id, @RequestParam Instant confirmedAt,
            @RequestParam(defaultValue = "0") long after,
            @RequestHeader(value = "X-TicketFlow-Notification-Token", defaultValue = "") String token) {
        authorize(token);
        if (id < 1 || after < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return changes.since(id, confirmedAt, after);
    }

    private void authorize(String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
    }

    record Schedule(String status, Instant startsAt, String venue) {}
}
