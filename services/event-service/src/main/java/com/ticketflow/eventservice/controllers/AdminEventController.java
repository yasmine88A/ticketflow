package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.AdminEventResponse;
import com.ticketflow.eventservice.dto.EventDetails;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.services.EventService;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/events")
public class AdminEventController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminEventController.class);
    private final EventService service;

    public AdminEventController(EventService service) {
        this.service = service;
    }

    @GetMapping
    public AdminEventPage list(@RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "20") int size) {
        var events = service.listForAdmin(page, size);
        return new AdminEventPage(events.map(this::view).getContent(), events.hasNext());
    }

    @GetMapping("/{id}")
    public AdminEventResponse detail(@PathVariable Long id) {
        return view(service.getForAdmin(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminEventResponse create(@Valid @RequestBody EventDetails request, @AuthenticationPrincipal Jwt jwt) {
        return audited("create", jwt, service.createDraft(request));
    }

    @PutMapping("/{id}")
    public AdminEventResponse update(@PathVariable Long id, @Valid @RequestBody EventDetails request,
                                     @AuthenticationPrincipal Jwt jwt) {
        return audited("update", jwt, service.updateDraft(id, request));
    }

    @PostMapping("/{id}/publish")
    public AdminEventResponse publish(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return audited("publish", jwt, service.changeStatus(id, EventStatus.PUBLISHED));
    }

    @PostMapping("/{id}/unpublish")
    public AdminEventResponse unpublish(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return audited("unpublish", jwt, service.changeStatus(id, EventStatus.DRAFT));
    }

    @PostMapping("/{id}/close")
    public AdminEventResponse close(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return audited("close", jwt, service.changeStatus(id, EventStatus.CLOSED));
    }

    private AdminEventResponse audited(String action, Jwt jwt, Event event) {
        LOG.info("catalogue action={} actor={} eventId={} status={}", action, jwt.getSubject(),
                event.getId(), event.getStatus());
        return view(event);
    }

    private AdminEventResponse view(Event event) {
        return new AdminEventResponse(service.response(event), event.getStatus());
    }

    public record AdminEventPage(List<AdminEventResponse> items, boolean hasNext) {
    }
}
