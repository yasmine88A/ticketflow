package com.ticketflow.notification;

import java.time.Instant;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "event-service")
interface EventScheduleClient {
    @GetMapping("/internal/notifications/events/{id}")
    Schedule schedule(@PathVariable("id") long id, @RequestHeader("X-TicketFlow-Notification-Token") String token);

    record Schedule(String status, Instant startsAt, String venue) {}
}
