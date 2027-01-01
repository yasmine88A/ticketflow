package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.clients.BookingReportClient;
import com.ticketflow.eventservice.dto.AdminEventResponse;
import com.ticketflow.eventservice.dto.EventDetails;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.services.EventService;
import com.ticketflow.eventservice.services.InventoryService;
import com.fasterxml.jackson.annotation.JsonInclude;
import feign.FeignException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/events")
public class AdminEventController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminEventController.class);
    private final EventService service;
    private final BookingReportClient reportClient;
    private final Clock clock;
    private final String reportToken;

    public AdminEventController(EventService service, BookingReportClient reportClient, Clock clock,
            @Value("${TICKETFLOW_REPORT_TOKEN:}") String reportToken) {
        this.service = service;
        this.reportClient = reportClient;
        this.clock = clock;
        this.reportToken = reportToken;
    }

    @GetMapping
    public AdminEventPage list(@RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "20") int size,
                               Authentication authentication, @AuthenticationPrincipal Jwt jwt) {
        var events = service.listForManagement(page, size, isAdmin(authentication), jwt.getSubject());
        return new AdminEventPage(events.map(this::view).getContent(), events.hasNext());
    }

    @GetMapping("/{id}/summary")
    public EventSummary summary(@PathVariable long id, Authentication authentication, @AuthenticationPrincipal Jwt jwt) {
        var asOf = clock.instant();
        var inventory = service.reportInventory(id, isAdmin(authentication), jwt.getSubject(), asOf);
        BookingReportClient.Report report;
        try {
            report = reportClient.summary(id, asOf.toString(), reportToken);
        } catch (FeignException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Synthèse temporairement indisponible.", unavailable);
        }
        if (report == null || report.reservationsByStatus() == null || report.grossMad() == null || report.refundedMad() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Synthèse temporairement indisponible.");
        }
        return new EventSummary(id, inventory.eventName(), asOf, inventory.stock(), report.reservationsByStatus(),
                report.grossMad(), report.refundedMad(), report.grossMad().subtract(report.refundedMad()),
                inventory.managerSubject());
    }

    @PutMapping("/{id}/manager")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assignManager(@PathVariable long id, @Valid @RequestBody ManagerAssignment assignment,
                              @AuthenticationPrincipal Jwt jwt) {
        service.assignManager(id, assignment.managerSubject());
        LOG.info("catalogue action=assign-manager actor={} eventId={}", jwt.getSubject(), id);
    }

    @GetMapping("/{id}")
    public AdminEventResponse detail(@PathVariable Long id, Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return view(service.getForManagement(id, scope(auth, jwt)));
    }

    @PostMapping
    public ResponseEntity<AdminEventResponse> create(@Valid @RequestBody EventDetails request,
            Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        var event = service.createDraft(request, scope(auth, jwt));
        return ResponseEntity.created(URI.create("/api/v1/admin/events/" + event.getId())).body(audited("create", jwt, event));
    }

    @PutMapping("/{id}")
    public AdminEventResponse update(@PathVariable Long id, @Valid @RequestBody EventDetails request,
                                     Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return audited("update", jwt, service.updateDraft(id, request, scope(auth, jwt)));
    }

    @PostMapping("/{id}/publish")
    public AdminEventResponse publish(@PathVariable Long id, Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return audited("publish", jwt, service.changeStatus(id, EventStatus.PUBLISHED, scope(auth, jwt)));
    }

    @PostMapping("/{id}/unpublish")
    public AdminEventResponse unpublish(@PathVariable Long id, Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return audited("unpublish", jwt, service.changeStatus(id, EventStatus.DRAFT, scope(auth, jwt)));
    }

    @PostMapping("/{id}/close")
    public AdminEventResponse close(@PathVariable Long id, Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return audited("close", jwt, service.changeStatus(id, EventStatus.CLOSED, scope(auth, jwt)));
    }

    @PostMapping("/{id}/archive")
    public AdminEventResponse archive(@PathVariable Long id, Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return audited("archive", jwt, service.changeStatus(id, EventStatus.ARCHIVED, scope(auth, jwt)));
    }

    private AdminEventResponse audited(String action, Jwt jwt, Event event) {
        LOG.info("catalogue action={} actor={} eventId={} status={}", action, jwt.getSubject(),
                event.getId(), event.getStatus());
        return view(event);
    }

    private AdminEventResponse view(Event event) {
        return new AdminEventResponse(service.response(event), event.getStatus());
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static EventService.ManagementScope scope(Authentication auth, Jwt jwt) {
        return new EventService.ManagementScope(isAdmin(auth), jwt.getSubject());
    }

    public record ManagerAssignment(@Size(max = 255) String managerSubject) {}
    public record EventSummary(long eventId, String eventName, Instant calculatedAt, InventoryService.Stock inventory,
                               Map<String, Long> reservationsByStatus, BigDecimal grossMad, BigDecimal refundedMad,
                               BigDecimal netMad, @JsonInclude(JsonInclude.Include.NON_NULL) String managerSubject) {}

    public record AdminEventPage(List<AdminEventResponse> items, boolean hasNext) {
    }
}
