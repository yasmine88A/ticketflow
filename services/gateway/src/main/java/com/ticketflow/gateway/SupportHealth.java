package com.ticketflow.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
class SupportHealth {
    private static final List<String> SERVICES = List.of("customer-service", "event-service", "booking-service",
            "payment-service", "ticket-service", "notification-service");
    private static final Set<String> ALLOWED_ROLES = Set.of("SUPPORT", "ADMIN");
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);
    private final DiscoveryClient discovery;
    private final MeterRegistry metrics;
    private final WebClient probes = WebClient.create();
    private final Map<String, URI> dependencies;

    SupportHealth(DiscoveryClient discovery, MeterRegistry metrics,
            @Value("${ticketflow.support.config-health:http://localhost:8888/actuator/health}") URI config,
            @Value("${ticketflow.support.discovery-health:http://localhost:8761/actuator/health}") URI eureka,
            @Value("${ticketflow.security.jwk-set-uri:http://localhost:8180/realms/ticketflow/protocol/openid-connect/certs}") URI identity) {
        this.discovery = discovery;
        this.metrics = metrics;
        this.dependencies = Map.of("config-server", config, "discovery-server", eureka, "keycloak", identity);
    }

    @GetMapping("/api/v1/support/health")
    Mono<ResponseEntity<HealthReport>> health(@AuthenticationPrincipal Jwt jwt) {
        var access = jwt.getClaimAsMap("realm_access");
        if (access == null || !(access.get("roles") instanceof Collection<?> roles)
                || roles.stream().noneMatch(ALLOWED_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var services = Flux.fromIterable(SERVICES)
                .flatMap(service -> registeredHealth(service).map(available -> Map.entry(service, available)), 6);
        var infrastructure = Flux.fromIterable(dependencies.entrySet())
                .flatMap(dependency -> probe(dependency.getValue()).map(available -> Map.entry(dependency.getKey(), available)));
        return Flux.merge(services, infrastructure).collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .map(results -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(new HealthReport(results, recentServerErrors())));
    }

    private Mono<Boolean> registeredHealth(String name) {
        return Mono.fromCallable(() -> discovery.getInstances(name)).subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(Flux::fromIterable).take(3)
                .flatMap(instance -> probe(instance.getUri().resolve("/actuator/health")), 3)
                .any(Boolean::booleanValue).timeout(PROBE_TIMEOUT).onErrorReturn(false);
    }

    private Mono<Boolean> probe(URI uri) {
        return probes.get().uri(uri).exchangeToMono(response ->
                Mono.just(response.statusCode().is2xxSuccessful())).timeout(PROBE_TIMEOUT).onErrorReturn(false);
    }

    private long recentServerErrors() {
        return metrics.find("http.server.requests").tag("outcome", "SERVER_ERROR").timers().stream()
                .mapToLong(Timer::count).sum();
    }

    record HealthReport(Map<String, Boolean> services, long gatewayServerErrors) {}
}
