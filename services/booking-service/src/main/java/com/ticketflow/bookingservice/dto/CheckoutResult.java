package com.ticketflow.bookingservice.dto;

import java.time.Instant;

public record CheckoutResult(CheckoutState status, Instant confirmedAt, Instant eventStartsAt, String venue, String attendanceNotes) {
    public CheckoutResult(CheckoutState status, Instant confirmedAt, Instant eventStartsAt, String venue) {
        this(status, confirmedAt, eventStartsAt, venue, null);
    }
}
