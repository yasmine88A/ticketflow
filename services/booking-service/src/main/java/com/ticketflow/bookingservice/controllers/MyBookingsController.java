package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.dto.BookingResponse;
import com.ticketflow.bookingservice.services.BookingService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
public class MyBookingsController {
    private final BookingService service;
    public MyBookingsController(BookingService service) { this.service = service; }

    @GetMapping("/api/v1/me/bookings")
    public List<BookingResponse> mine(@AuthenticationPrincipal Jwt jwt) {
        return service.getMine(jwt.getSubject()).stream().map(service::response).toList();
    }
}
