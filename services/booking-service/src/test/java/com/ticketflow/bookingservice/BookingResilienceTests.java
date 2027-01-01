package com.ticketflow.bookingservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import com.ticketflow.bookingservice.services.BookingService;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.cloud.openfeign.circuitbreaker.enabled=true",
        "spring.cloud.openfeign.client.config.event-service.connectTimeout=1000",
        "spring.cloud.openfeign.client.config.event-service.readTimeout=1000"
})
class BookingResilienceTests {
    private static final Set<String> COMMITTED = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean LOSE_REPLY = new AtomicBoolean(true);
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final HttpServer EVENTS;

    static {
        try {
            EVENTS = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var json = JsonMapper.builder().build();
            EVENTS.createContext("/internal/inventory/holds/", exchange -> {
                CALLS.incrementAndGet();
                var request = json.readTree(exchange.getRequestBody());
                COMMITTED.add(exchange.getRequestURI().getPath());
                if (LOSE_REPLY.get()) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }
                byte[] data = ("""
                        {"outcome":"HELD","eventName":"HTTP demo","tierLabel":"Standard",
                        "unitPriceMad":12.5,"totalMad":25,"expiresAt":"%s"}
                        """.formatted(request.path("requestedUntil").asString())).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();
            });
            EVENTS.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.event-service.url",
                () -> "http://127.0.0.1:" + EVENTS.getAddress().getPort());
    }
    @Autowired BookingService service;
    @Autowired BookingRepository repository;
    @Autowired CircuitBreakerRegistry circuits;
    @AfterAll static void stop() { EVENTS.stop(0); }

    @Test void httpFailureAfterRemoteCommitRecoversTheSameRequestEvenAfterAnOpenCircuit() {
        var request = new CreateBookingRequest(7L, 2L, 2);
        UUID key = UUID.randomUUID();
        var pending = service.create(request, "alice", key);
        assertThat(pending.status()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(COMMITTED).hasSize(1);
        var circuit = circuits.circuitBreaker("EventClienthold");
        circuit.transitionToOpenState();
        int before = CALLS.get();
        assertThat(service.create(request, "alice", key).status()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(CALLS.get()).isEqualTo(before);
        circuit.reset();
        LOSE_REPLY.set(false);
        var recovered = service.resolve(repository.findById(pending.booking().id()).orElseThrow());
        assertThat(recovered.getOutcome()).isEqualTo(Outcome.HELD);
        assertThat(recovered.getTotalMad()).isEqualByComparingTo("25");
        assertThat(service.create(request, "alice", key).booking().id()).isEqualTo(pending.booking().id());
        assertThat(COMMITTED).hasSize(1);
    }
}
