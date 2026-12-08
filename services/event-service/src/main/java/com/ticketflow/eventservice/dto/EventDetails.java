package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import java.util.List;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record EventDetails(
        @NotBlank @Size(max = 255) String name,
        @NotBlank @Size(max = 4000) String description,
        @NotNull OffsetDateTime startsAt,
        @NotBlank @Size(max = 255) String venue,
        @NotBlank @Size(max = 100) String category,
        @NotNull @Positive @Max(Integer.MAX_VALUE) @Digits(integer = 10, fraction = 0) BigDecimal capacity,
        @NotNull @Size(min = 1, max = 12) List<@NotNull @Valid TierInput> tiers) {
}
