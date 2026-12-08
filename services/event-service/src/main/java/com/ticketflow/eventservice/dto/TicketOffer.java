package com.ticketflow.eventservice.dto;

import java.math.BigDecimal;

public record TicketOffer(long id, String label, BigDecimal unitPriceMad, int capacity,
                          int maxPerOrder, int available) {
}
