package com.ticketflow.eventservice.services;

import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class CatalogueTime {
    public static final ZoneId ZONE = ZoneId.of("Africa/Casablanca");

    private CatalogueTime() {}

    public static String local(OffsetDateTime instant) {
        return instant == null ? null : instant.atZoneSameInstant(ZONE).toLocalDateTime().toString();
    }

    public static OffsetDateTime resolve(OffsetDateTime instant, LocalDateTime local) {
        if (local == null && instant != null) return instant;
        if (local == null || instant != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indiquez une seule date de début.");
        }
        var offsets = ZONE.getRules().getValidOffsets(local);
        if (offsets.size() != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cette heure locale est ambiguë ou inexistante au Maroc.");
        }
        return local.atOffset(offsets.getFirst());
    }
}
