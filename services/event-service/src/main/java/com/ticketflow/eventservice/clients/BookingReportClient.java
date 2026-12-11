package com.ticketflow.eventservice.clients;

import java.math.BigDecimal;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "booking-service")
public interface BookingReportClient {
    @GetMapping("/internal/reports/events/{eventId}")
    Report summary(@PathVariable long eventId, @RequestParam("asOf") String asOf,
                   @RequestHeader("X-TicketFlow-Report-Token") String token);

    record Report(Map<String, Long> reservationsByStatus, BigDecimal grossMad, BigDecimal refundedMad) {}
}
