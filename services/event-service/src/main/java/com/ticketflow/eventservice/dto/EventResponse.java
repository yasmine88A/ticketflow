package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.Event;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record EventResponse(Long id, String name, String description, OffsetDateTime startsAt,
                            String venue, String category, BigDecimal priceMad, Integer capacity,
                            List<TicketOffer> tiers, String availability, String city) {

    public static EventResponse from(Event event, List<TicketOffer> tiers, String availability) {
        return new EventResponse(event.getId(), event.getName(), event.getDescription(), event.getStartsAt(),
                event.getVenue(), event.getCategory(), event.getPriceMad(), event.getCapacity(), tiers, availability,
                event.getCity());
    }
}
