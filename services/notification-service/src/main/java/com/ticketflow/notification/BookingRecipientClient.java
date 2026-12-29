package com.ticketflow.notification;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "booking-service")
interface BookingRecipientClient {
    @GetMapping("/internal/notifications/bookings/{bookingId}")
    Recipient recipient(@PathVariable("bookingId") long bookingId,
                        @RequestHeader("X-TicketFlow-Notification-Token") String token);

    record Recipient(String ownerSubject, long eventId) {}
}
