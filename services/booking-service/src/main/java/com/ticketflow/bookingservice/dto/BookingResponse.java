package com.ticketflow.bookingservice.dto;

import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import java.math.BigDecimal;
import java.time.Instant;

public record BookingResponse(Long id, Long eventId, String eventName, String status, Long tierId, String tierLabel,
                              Integer quantity, BigDecimal unitPriceMad, BigDecimal totalMad, Instant expiresAt,
                              String rejectionCode, Instant confirmedAt, boolean ticketsIssued) {
    public static BookingResponse from(Booking booking, Instant now) {
        String status = "HISTORICAL";
        if (booking.getOutcome() == Outcome.PENDING) status = "PENDING";
        if (booking.getOutcome() == Outcome.HELD) status = booking.getExpiresAt().isAfter(now) ? "TEMPORARY" : "EXPIRED";
        if (!booking.visible()) status = "REJECTED";
        if (booking.getCheckoutState() == CheckoutState.PENDING) status = "CONFIRMING";
        if (booking.getCheckoutState() == CheckoutState.EXPIRED) status = "EXPIRED";
        if (booking.getCheckoutState() == CheckoutState.CONFIRMED) status = "CONFIRMED";
        if (booking.getCheckoutState() == CheckoutState.CONFLICT) status = "REJECTED";
        String rejection = booking.visible() ? null : booking.getOutcome().name();
        if (booking.getCheckoutState() == CheckoutState.CONFLICT) rejection = "CHECKOUT_CONFLICT";
        return new BookingResponse(booking.getId(), booking.getEventId(), booking.getEventName(), status,
                booking.getTierId(), booking.getTierLabel(), booking.getQuantity(),
                booking.getUnitPriceMad(), booking.getTotalMad(), booking.getExpiresAt(),
                rejection, booking.getConfirmedAt(), booking.isTicketsIssued());
    }
}
