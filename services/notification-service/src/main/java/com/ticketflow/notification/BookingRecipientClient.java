package com.ticketflow.notification;

import java.time.Instant;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "booking-service")
interface BookingRecipientClient {
    @GetMapping("/internal/notifications/bookings/{bookingId}")
    Recipient recipient(@PathVariable("bookingId") long bookingId,
                        @RequestHeader("X-TicketFlow-Notification-Token") String token);

    @GetMapping("/internal/notifications/upcoming")
    List<Upcoming> upcoming(@RequestParam("after") long after, @RequestHeader("X-TicketFlow-Notification-Token") String token);

    record Recipient(String ownerSubject, long eventId, boolean active) {}
    record Upcoming(long bookingId, long eventId, String ownerSubject, Instant startsAt, String venue, Instant confirmedAt) {}
}
