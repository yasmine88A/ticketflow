package com.ticketflow.bookingservice.controllers;

import com.ticketflow.bookingservice.dto.CheckoutResult;
import com.ticketflow.bookingservice.services.CheckoutService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/checkout/bookings")
public class CheckoutController {
    private final CheckoutService checkout;
    private final byte[] credential;

    public CheckoutController(CheckoutService checkout, @Value("${TICKETFLOW_PAYMENT_TOKEN:}") String token) {
        this.checkout = checkout;
        this.credential = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/{bookingId}")
    public CheckoutService.Quote quote(@PathVariable long bookingId, @RequestHeader("X-TicketFlow-Subject") String owner,
                @RequestHeader(value = "X-TicketFlow-Payment-Token", defaultValue = "") String token) {
        authorize(token);
        return checkout.quote(bookingId, owner);
    }

    @PutMapping("/{bookingId}/payments/{attemptId}")
    public CheckoutResult confirm(@PathVariable long bookingId, @PathVariable UUID attemptId,
                @RequestBody PaymentAuthorization authorization,
                @RequestHeader(value = "X-TicketFlow-Payment-Token", defaultValue = "") String token) {
        authorize(token);
        return checkout.authorize(bookingId, attemptId, authorization.ownerSubject(), authorization.amountMad());
    }

    private void authorize(String token) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
    }

    public record PaymentAuthorization(String ownerSubject, BigDecimal amountMad) {}
}
