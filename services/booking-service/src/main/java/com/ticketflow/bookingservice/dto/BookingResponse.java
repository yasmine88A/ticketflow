package com.ticketflow.bookingservice.dto;

import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import java.math.BigDecimal;
import java.time.Instant;

public record BookingResponse(Long id, Long eventId, String eventName, String status, Long tierId, String tierLabel,
                              Integer quantity, BigDecimal unitPriceMad, BigDecimal totalMad, Instant expiresAt,
                              String rejectionCode, Instant confirmedAt, boolean ticketsIssued, boolean canCancel,
                              CancellationState cancellationStage, String cancellationRefusal, Instant cancelledAt,
                              BigDecimal refundAmountMad, Instant eventStartsAt, String eventVenue, String attendanceNotes) {
    public static BookingResponse from(Booking booking, Instant now, boolean cancellationEnabled) {
        var stage = booking.getCancellationState();
        String status = statusOf(booking, now);
        String rejection = booking.visible() ? null : booking.getOutcome().name();
        if (booking.getCheckoutState() == CheckoutState.CONFLICT) rejection = "CHECKOUT_CONFLICT";
        boolean canCancel = cancellationEnabled && stage == null
                && ("TEMPORARY".equals(status) || "CONFIRMED".equals(status));
        return new BookingResponse(booking.getId(), booking.getEventId(), booking.getEventName(), status,
                booking.getTierId(), booking.getTierLabel(), booking.getQuantity(),
                booking.getUnitPriceMad(), booking.getTotalMad(), booking.getExpiresAt(),
                rejection, booking.getConfirmedAt(), booking.isTicketsIssued(), canCancel,
                stage, booking.getCancellationRefusal(), booking.getCancelledAt(), booking.getRefundAmountMad(),
                booking.getConfirmedEventStart(), booking.getConfirmedVenue(), booking.getConfirmedAttendanceNotes());
    }

    public static String statusOf(Booking booking, Instant now) {
        return statusOf(booking.getCancellationState(), booking.getCheckoutState(), booking.getOutcome(),
                booking.getExpiresAt() != null && booking.getExpiresAt().isAfter(now));
    }

    public static String statusOf(CancellationState stage, CheckoutState checkout, Outcome outcome, boolean holdActive) {
        if (stage == CancellationState.CANCELLED) return "CANCELLED";
        if (stage != null && stage.inProgress()) return "CANCELLING";
        if (checkout == CheckoutState.PENDING) return "CONFIRMING";
        if (checkout == CheckoutState.EXPIRED) return "EXPIRED";
        if (checkout == CheckoutState.CONFIRMED) return "CONFIRMED";
        if (checkout == CheckoutState.CONFLICT) return "REJECTED";
        if (outcome == null) return "HISTORICAL";
        if (outcome == Outcome.PENDING) return "PENDING";
        if (outcome == Outcome.HELD) return holdActive ? "TEMPORARY" : "EXPIRED";
        return "REJECTED";
    }
}
