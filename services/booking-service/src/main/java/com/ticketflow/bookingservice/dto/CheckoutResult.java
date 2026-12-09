package com.ticketflow.bookingservice.dto;

import java.time.Instant;

public record CheckoutResult(CheckoutState status, Instant confirmedAt, Instant eventStartsAt, String venue) {}
