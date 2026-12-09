package com.ticketflow.bookingservice.clients;

import com.ticketflow.bookingservice.dto.HoldDecision;
import com.ticketflow.bookingservice.dto.CheckoutResult;
import com.ticketflow.bookingservice.dto.HoldRequest;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "event-service")
public interface EventClient {

    @PutMapping("/internal/inventory/holds/{operation}")
    HoldDecision hold(@PathVariable("operation") UUID operation,
                      @RequestHeader("X-TicketFlow-Inventory-Token") String credential,
                      @RequestBody HoldRequest request);

    @PutMapping("/internal/inventory/holds/{operation}/confirmations/{paymentId}")
    CheckoutResult confirm(@PathVariable UUID operation, @PathVariable UUID paymentId,
                           @RequestHeader("X-TicketFlow-Inventory-Token") String credential);
}
