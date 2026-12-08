package com.ticketflow.eventservice.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record HoldDecision(Outcome outcome, String eventName, String tierLabel,
                           BigDecimal unitPriceMad, BigDecimal totalMad, Instant expiresAt) {
    public enum Outcome { HELD, NOT_FOUND, SALES_CLOSED, UNKNOWN_TIER, ORDER_LIMIT, SOLD_OUT, EXPIRED }

    public static HoldDecision reject(Outcome outcome) {
        return new HoldDecision(outcome, null, null, null, null, null);
    }
}
