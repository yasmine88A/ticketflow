package com.ticketflow.bookingservice.dto;

public record CreateBookingRequest(Long eventId, Long tierId, Integer quantity) {
}
