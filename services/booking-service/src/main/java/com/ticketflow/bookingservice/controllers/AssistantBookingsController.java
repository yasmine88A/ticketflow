package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AssistantBookingsController {
    private final BookingRepository bookings;
    private final byte[] credential;

    AssistantBookingsController(BookingRepository bookings, @Value("${TICKETFLOW_TELEGRAMBOOKING_TOKEN:}") String token) {
        this.bookings = bookings;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/internal/assistant/bookings")
    ResponseEntity<List<Summary>> read(@RequestParam(required = false) Long id,
            @RequestHeader(value = "X-TicketFlow-Owner", defaultValue = "") String owner,
            @RequestHeader(value = "X-TicketFlow-Telegram-Token", defaultValue = "") String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        if (owner.isBlank() || owner.length() > 255) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        List<Booking> rows = id == null ? bookings.findTop10ByOwnerSubjectOrderByIdDesc(owner)
                : List.of(bookings.findByIdAndOwnerSubject(id, owner)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        Instant now = Instant.now();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows.stream()
                .map(row -> new Summary(row.getId(), row.getEventName(), row.getQuantity(), BookingResponse.statusOf(row, now)))
                .toList());
    }

    record Summary(long id, String eventName, Integer quantity, String status) {}
}
