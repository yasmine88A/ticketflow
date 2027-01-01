package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CancellationState;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class BookingSupportController {
    private final BookingRepository bookings;

    BookingSupportController(BookingRepository bookings) { this.bookings = bookings; }

    @GetMapping("/api/v1/support/bookings/{id}")
    ResponseEntity<CaseStatus> status(@PathVariable long id) {
        var row = bookings.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CaseStatus(id,
                BookingResponse.statusOf(row, Instant.now()), row.getCancellationState(), row.isTicketsIssued()));
    }

    record CaseStatus(long id, String status, CancellationState cancellationStage, boolean ticketsIssued) {}
}
