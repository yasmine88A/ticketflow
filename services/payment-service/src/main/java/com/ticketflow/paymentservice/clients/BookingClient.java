package com.ticketflow.paymentservice.clients;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "booking-service")
public interface BookingClient {
    @GetMapping("/internal/checkout/bookings/{bookingId}")
    Quote quote(@PathVariable long bookingId, @RequestHeader("X-TicketFlow-Subject") String owner,
                @RequestHeader("X-TicketFlow-Payment-Token") String token);

    @PutMapping("/internal/checkout/bookings/{bookingId}/payments/{attemptId}")
    Settlement authorize(@PathVariable long bookingId, @PathVariable UUID attemptId,
                         @RequestHeader("X-TicketFlow-Payment-Token") String token,
                         @RequestBody Authorization request);

    record Quote(String status, BigDecimal amountMad, Instant expiresAt) {}
    record Authorization(String ownerSubject, BigDecimal amountMad) {}
    record Settlement(String status, Instant confirmedAt) {}
}
