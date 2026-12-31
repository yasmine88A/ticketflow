package com.ticketflow.notification;

import java.time.Instant;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "event-service")
interface EventScheduleClient {
    @GetMapping("/internal/notifications/events/{id}")
    Schedule schedule(@PathVariable("id") long id, @RequestHeader("X-TicketFlow-Notification-Token") String token);

    @GetMapping("/internal/notifications/events/{id}/changes")
    List<Change> changes(@PathVariable("id") long id, @RequestParam("confirmedAt") String confirmedAt,
                         @RequestParam("after") long after, @RequestHeader("X-TicketFlow-Notification-Token") String token);

    record Schedule(String status, Instant startsAt, String venue) {}
    record Change(long id, String kind) {}
}
