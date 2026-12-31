package com.ticketflow.gateway;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
class SupportHealth {
    private static final List<String> SERVICES = List.of("customer-service", "event-service", "booking-service",
            "payment-service", "ticket-service", "notification-service");
    private static final Set<String> ALLOWED_ROLES = Set.of("SUPPORT", "ADMIN");
    private final DiscoveryClient discovery;

    SupportHealth(DiscoveryClient discovery) { this.discovery = discovery; }

    @GetMapping("/api/v1/support/health")
    Mono<ResponseEntity<Map<String, Boolean>>> registry(@AuthenticationPrincipal Jwt jwt) {
        var access = jwt.getClaimAsMap("realm_access");
        if (access == null || !(access.get("roles") instanceof Collection<?> roles)
                || roles.stream().noneMatch(ALLOWED_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return Mono.fromCallable(() -> {
            Map<String, Boolean> status = new LinkedHashMap<>();
            SERVICES.forEach(service -> status.put(service, !discovery.getInstances(service).isEmpty()));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status);
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
