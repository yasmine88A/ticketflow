package com.ticketflow.bookingservice.clients;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "payment-service")
public interface PaymentClient {
    @PutMapping("/internal/payments/attempts/{attemptId}/refunds/{bookingId}")
    Refund refund(@PathVariable UUID attemptId, @PathVariable long bookingId,
                  @RequestHeader("X-TicketFlow-Payment-Token") String token);

    record Refund(BigDecimal amountMad) {}
}
