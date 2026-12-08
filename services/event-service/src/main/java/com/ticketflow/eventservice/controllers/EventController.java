package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.services.EventService;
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

    public EventController(EventService service) {
        this.service = service;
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

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventResponse create(@RequestBody CreateEventRequest request, @AuthenticationPrincipal Jwt jwt) {
        var event = service.createLegacyDraft(request.name());
        LOG.info("catalogue action=create actor={} eventId={} status={}", jwt.getSubject(), event.getId(), event.getStatus());
        return service.response(event);
    }
}
