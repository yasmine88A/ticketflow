package com.ticketflow.bookingservice.clients;

import java.time.Instant;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "ticket-service")
public interface TicketClient {
    @PutMapping("/internal/tickets/bookings/{bookingId}")
    Issued issue(@PathVariable long bookingId, @RequestHeader("X-TicketFlow-Ticket-Token") String token,
                 @RequestBody IssueRequest request);

    record IssueRequest(String ownerSubject, long eventId, String eventName, String tierLabel,
                        int quantity, Instant confirmedAt, Instant eventStartsAt, String venue) {}
    record Issued(int count) {}
}
