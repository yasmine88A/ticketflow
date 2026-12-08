package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.services.BookingService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/bookings", "/api/v1/bookings"})
public class BookingController {

    private final BookingService service;

    public BookingController(BookingService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<BookingResponse> create(
            @RequestHeader("Idempotency-Key") UUID key, @RequestBody CreateBookingRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        var submission = service.create(request, jwt.getSubject(), key);
        return ResponseEntity.status(submission.status()).body(submission.booking());
    }

    @GetMapping
    public List<BookingResponse> getAll(@AuthenticationPrincipal Jwt jwt) {
        return service.getMine(jwt.getSubject())
                .stream()
                .map(service::response)
                .toList();
    }

    @GetMapping("/{id}")
    public BookingResponse get(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return service.response(service.getMine(id, jwt.getSubject()));
    }
}
