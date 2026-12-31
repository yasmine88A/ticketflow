package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.services.EventService;
import com.ticketflow.eventservice.services.FilteredCatalogue;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping({"/api/events", "/api/v1/events"})
public class EventController {
    private static final Logger LOG = LoggerFactory.getLogger(EventController.class);

    private final EventService service;
    private final FilteredCatalogue filtered;

    public EventController(EventService service, FilteredCatalogue filtered) {
        this.service = service;
        this.filtered = filtered;
    }

    @GetMapping
    public List<EventResponse> list(@RequestParam(defaultValue = "") String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "12") int size) {
        return service.list(q, page, size).stream().map(service::response).toList();
    }

    @GetMapping("/{id}")
    public EventResponse get(@PathVariable("id") Long id) {
        return service.response(service.get(id));
    }

    @GetMapping("/search")
    public FilteredCatalogue.Result search(@RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) String category, @RequestParam(required = false) String city,
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) BigDecimal priceBelowMad, @RequestParam(required = false) LocalTime startsAfter,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "6") int size) {
        return filtered.search(q, category, city, from, to, priceBelowMad, startsAfter, page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventResponse create(@RequestBody CreateEventRequest request, @AuthenticationPrincipal Jwt jwt) {
        var event = service.createLegacyDraft(request.name());
        LOG.info("catalogue action=create actor={} eventId={} status={}", jwt.getSubject(), event.getId(), event.getStatus());
        return service.response(event);
    }
}
