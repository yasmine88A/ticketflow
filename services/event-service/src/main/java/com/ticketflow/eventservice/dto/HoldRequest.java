package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;

public record HoldRequest(@Positive long eventId, @Positive long tierId,
                          @Positive int quantity, @NotNull Instant requestedUntil) {
}
