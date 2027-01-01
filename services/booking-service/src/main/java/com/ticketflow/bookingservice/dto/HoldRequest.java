package com.ticketflow.bookingservice.dto;

import java.time.Instant;

public record HoldRequest(long eventId, long tierId, int quantity, Instant requestedUntil) {}
