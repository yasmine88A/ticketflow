package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record TierInput(
        @NotBlank @Size(max = 100) String label,
        @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal unitPriceMad,
        @NotNull @Positive @Max(Integer.MAX_VALUE) @Digits(integer = 10, fraction = 0) BigDecimal capacity,
        @NotNull @Positive @Max(100) @Digits(integer = 3, fraction = 0) BigDecimal maxPerOrder) {
}
