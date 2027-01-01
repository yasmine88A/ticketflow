package com.ticketflow.bookingservice;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.dto.HoldDecision;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.dto.HoldRequest;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.net.InetSocketAddress;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BookingSecurityTests {
    private static final String ISSUER = "http://localhost:8180/realms/ticketflow";
    private static final RSAKey KEY;
    private static final HttpServer JWKS;
    static {
        try {
            KEY = new RSAKeyGenerator(2048).keyID("test-key").generate();
            JWKS = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            JWKS.createContext("/certs", exchange -> {
                byte[] json = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                exchange.getResponseBody().write(json);
                exchange.close();
            });
            JWKS.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("ticketflow.security.jwk-set-uri", () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/certs");
    }

    @Autowired MockMvc mvc;
    @Autowired BookingRepository repository;
    @MockitoBean EventClient events;
    @MockitoBean Clock clock;

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final String VALID = "{\"eventId\":7,\"tierId\":2,\"quantity\":2}";

    @BeforeEach void clean() {
        repository.deleteAll();
        when(clock.instant()).thenReturn(NOW);
    }
    @AfterAll static void stop() { JWKS.stop(0); }

    private static String token(String subject, List<String> roles, String issuer, String audience,
                                Instant expiry, RSAKey key) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer(issuer).audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(600))).expirationTime(Date.from(expiry))
                .claim("realm_access", Map.of("roles", roles)).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return "Bearer " + jwt.serialize();
    }
    private static String user(String name) throws Exception {
        return token(name, List.of("CUSTOMER"), ISSUER, "ticketflow-api", Instant.now().plusSeconds(300), KEY);
    }
    private void held() {
        when(events.hold(any(), anyString(), any())).thenAnswer(call -> {
            HoldRequest request = call.getArgument(2);
            return new HoldDecision(Outcome.HELD, "Événement démo", "Standard",
                    new BigDecimal("15.50"), new BigDecimal("31.00"), request.requestedUntil());
        });
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder reserve(String user, UUID key, String body) throws Exception {
        return post("/api/v1/bookings").header("Authorization", user(user))
                .header("Idempotency-Key", key.toString()).contentType("application/json").content(body);
    }

    @Test void anonymousCannotCreateReadOrUseLegacyRoutes() throws Exception {
        for (String route : List.of("/api/bookings", "/api/v1/bookings", "/api/v1/me/bookings", "/api/v1/bookings/1")) {
            mvc.perform(get(route)).andExpect(status().isUnauthorized());
        }
        for (String route : List.of("/api/bookings", "/api/v1/bookings")) {
            mvc.perform(post(route).contentType("application/json").content("{\"eventId\":7}"))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(repository.count()).isZero();
        verifyNoInteractions(events);
    }

    @Test void createsWithVerifiedSubjectAndIgnoresBrowserIdentity() throws Exception {
        held();
        mvc.perform(reserve("alice", UUID.randomUUID(),
                "{\"eventId\":7,\"tierId\":2,\"quantity\":2,\"ownerSubject\":\"bob\",\"customerId\":99,\"totalMad\":1}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.eventId").value(7))
                .andExpect(jsonPath("$.eventName").value("Événement démo"))
                .andExpect(jsonPath("$.totalMad").value(31.0))
                .andExpect(jsonPath("$.status").value("TEMPORARY"))
                .andExpect(jsonPath("$.ownerSubject").doesNotExist());
        assertThat(repository.findAll()).singleElement().satisfies(booking -> {
            assertThat(booking.getOwnerSubject()).isEqualTo("alice");
            assertThat(booking.getEventId()).isEqualTo(7L);
        });
        verify(events).hold(any(), anyString(), eq(new HoldRequest(7, 2, 2, NOW.plusSeconds(600))));
    }

    @Test void usersAreIsolatedAndLegacyRowsStayUnowned() throws Exception {
        var alice = repository.save(new Booking(7L, "alice", "Alice event"));
        var bob = repository.save(new Booking(8L, "bob", "Bob event"));
        var legacy = repository.save(new Booking(9L));
        for (String path : List.of("/api/bookings", "/api/v1/bookings", "/api/v1/me/bookings?ownerSubject=bob")) {
            mvc.perform(get(path).header("Authorization", user("alice")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(alice.getId()));
        }
        mvc.perform(get("/api/v1/me/bookings").header("Authorization", user("bob")))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(bob.getId()));
        for (String prefix : List.of("/api/bookings/", "/api/v1/bookings/")) {
            mvc.perform(get(prefix + alice.getId()).header("Authorization", user("alice"))).andExpect(status().isOk());
            mvc.perform(get(prefix + bob.getId()).header("Authorization", user("alice"))).andExpect(status().isNotFound());
            mvc.perform(get(prefix + alice.getId()).header("Authorization", user("bob"))).andExpect(status().isNotFound());
            mvc.perform(get(prefix + legacy.getId()).header("Authorization", user("alice"))).andExpect(status().isNotFound());
        }
        assertThat(repository.findById(legacy.getId()).orElseThrow().getOwnerSubject()).isNull();
    }

    @Test void rejectsInvalidSignaturesIssuersAudiencesExpiredAndMissingSubjects() throws Exception {
        var otherKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
        List<String> invalid = List.of("Bearer not-a-jwt",
                token("alice", List.of("CUSTOMER"), ISSUER, "ticketflow-api", Instant.now().plusSeconds(300), otherKey),
                token("alice", List.of("CUSTOMER"), "https://wrong-issuer", "ticketflow-api", Instant.now().plusSeconds(300), KEY),
                token("alice", List.of("CUSTOMER"), ISSUER, "another-api", Instant.now().plusSeconds(300), KEY),
                token("alice", List.of("CUSTOMER"), ISSUER, "ticketflow-api", Instant.now().minusSeconds(300), KEY),
                token(null, List.of("CUSTOMER"), ISSUER, "ticketflow-api", Instant.now().plusSeconds(300), KEY));
        for (String auth : invalid) {
            mvc.perform(post("/api/v1/bookings").header("Authorization", auth)
                    .contentType("application/json").content("{\"eventId\":7}")).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(events);
        assertThat(repository.count()).isZero();
    }

    @Test void requiresCustomerRole() throws Exception {
        mvc.perform(get("/api/v1/me/bookings").header("Authorization",
                token("alice", List.of(), ISSUER, "ticketflow-api", Instant.now().plusSeconds(300), KEY)))
                .andExpect(status().isForbidden());
    }

    @Test void invalidInputNeverCallsEventOrSaves() throws Exception {
        for (String body : List.of("{}", "{\"eventId\":0}", "{\"eventId\":-1}", "{\"eventId\":\"oops\"}", "null",
                VALID.replace("\"quantity\":2", "\"quantity\":-1"), VALID.replace("\"quantity\":2", "\"quantity\":1.5"))) {
            mvc.perform(reserve("alice", UUID.randomUUID(), body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(events);
        assertThat(repository.count()).isZero();
    }

    @Test void missingEventPersistsARefusalWithoutAnActiveHold() throws Exception {
        when(events.hold(any(), anyString(), any())).thenReturn(new HoldDecision(Outcome.NOT_FOUND, null, null, null, null, null));
        UUID key = UUID.randomUUID();
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isNotFound());
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isNotFound());
        assertThat(repository.findAll()).singleElement().extracting(Booking::getOutcome).isEqualTo(Outcome.NOT_FOUND);
        verify(events, times(1)).hold(any(), anyString(), any());
    }

    @Test void sameKeyCannotCreateAnotherReservationOrChangeTheQuantity() throws Exception {
        held();
        UUID key = UUID.randomUUID();
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isCreated());
        long id = repository.findAll().getFirst().getId();
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(reserve("alice", key, VALID.replace("\"quantity\":2", "\"quantity\":1"))).andExpect(status().isConflict());
        assertThat(repository.count()).isEqualTo(1);
        verify(events, times(1)).hold(any(), anyString(), any());
    }

    @Test void anExpiredRequestCannotBeReapplied() throws Exception {
        held();
        UUID key = UUID.randomUUID();
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isCreated());
        when(clock.instant()).thenReturn(NOW.plusSeconds(600));
        long id = repository.findAll().getFirst().getId();
        mvc.perform(get("/api/v1/bookings/" + id).header("Authorization", user("alice")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        mvc.perform(reserve("alice", key, VALID)).andExpect(status().isGone());
        assertThat(repository.count()).isEqualTo(1);
        verify(events, times(1)).hold(any(), anyString(), any());
    }

    @Test void timeoutLeavesOnlyAPendingRequestAndOnlyItsOwnerCanReadIt() throws Exception {
        when(events.hold(any(), anyString(), any())).thenThrow(
                new NoFallbackAvailableException("Timeout", new java.util.concurrent.TimeoutException()));
        mvc.perform(reserve("alice", UUID.randomUUID(), VALID)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.totalMad").doesNotExist());
        var pending = repository.findAll().getFirst();
        mvc.perform(get("/api/v1/bookings/" + pending.getId()).header("Authorization", user("bob")))
                .andExpect(status().isNotFound());
        assertThat(pending.getOutcome()).isEqualTo(Outcome.PENDING);
    }
}
