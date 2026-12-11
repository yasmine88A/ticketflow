package com.ticketflow.paymentservice;

import com.ticketflow.paymentservice.clients.BookingClient;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentApiTests {
    private static final BigDecimal TOTAL = new BigDecimal("25.00");
    @Autowired MockMvc http;
    @Autowired PaymentService payments;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient sql;
    @org.springframework.beans.factory.annotation.Value("${TICKETFLOW_PAYMENT_TOKEN}") String paymentToken;
    @MockitoBean BookingClient bookings;

    @Test void declinedAndCancelledAttemptsAreIdempotentAndNeverAskForConfirmation() throws Exception {
        temporary(101);
        UUID key = UUID.randomUUID();
        simulate(101, key, "FAILURE", "alice").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("FAILED"));
        simulate(101, key, "FAILURE", "alice").andExpect(status().isOk()).andExpect(jsonPath("$.amountMad").value(25));
        simulate(101, key, "SUCCESS", "alice").andExpect(status().isConflict());
        simulate(101, UUID.randomUUID(), "CANCELLED", "alice").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        verify(bookings, never()).authorize(anyLong(), any(), anyString(), any());
        http.perform(get("/api/v1/payments/101").with(customer("alice"))).andExpect(jsonPath("$.length()").value(2));
        http.perform(get("/api/v1/payments/101").with(customer("bob"))).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void persistsAmbiguousApprovalChecksOwnershipAndSettlesTheSameAttempt() throws Exception {
        temporary(102);
        UUID key = UUID.randomUUID();
        when(bookings.authorize(eq(102L), any(), anyString(), any()))
                .thenThrow(new NoFallbackAvailableException("Réponse perdue", new IllegalStateException()))
                .thenReturn(new BookingClient.Settlement("CONFIRMED", Instant.now()));
        simulate(102, key, "SUCCESS", "alice").andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("PROCESSING"));
        var id = payments.history(102, "alice").getFirst().id();
        http.perform(get("/api/v1/payments/attempts/{id}", id).with(customer("bob"))).andExpect(status().isNotFound());
        simulate(102, UUID.randomUUID(), "SUCCESS", "alice").andExpect(status().isConflict());
        simulate(102, key, "SUCCESS", "alice").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        verify(bookings, times(2)).authorize(eq(102L), eq(id), anyString(), eq(new BookingClient.Authorization("alice", TOTAL)));
    }

    @Test void simultaneousDifferentKeysCannotBothApproveAndExpiryRemainsTerminal() throws Exception {
        temporary(103);
        when(bookings.authorize(eq(103L), any(), anyString(), any()))
                .thenReturn(new BookingClient.Settlement("EXPIRED", null));
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> submit = () -> {
                gate.await();
                return simulate(103, UUID.randomUUID(), "SUCCESS", "alice").andReturn().getResponse().getStatus();
            };
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            gate.countDown();
            assertThat(java.util.List.of(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(payments.history(103, "alice")).singleElement()
                .extracting(attempt -> attempt.status().name()).isEqualTo("EXPIRED");
        verify(bookings, times(1)).authorize(eq(103L), any(), anyString(), any());
        when(bookings.quote(eq(104L), eq("alice"), anyString())).thenReturn(new BookingClient.Quote("EXPIRED", TOTAL, Instant.now()));
        simulate(104, UUID.randomUUID(), "SUCCESS", "alice").andExpect(status().isGone());
    }

    @Test void productionAndDefaultProfilesDisableSimulationEvenWithDemoAccidentallyEnabled() {
        var environment = new org.springframework.mock.env.MockEnvironment();
        var simulator = new PaymentSimulator(environment);
        assertThat(simulator.enabled()).isFalse();
        environment.setActiveProfiles("demo");
        assertThat(simulator.enabled()).isTrue();
        environment.setActiveProfiles("demo", "production");
        assertThat(simulator.enabled()).isFalse();
    }

    @Test void errorDispatchPreservesServerFailureAndDirectErrorEndpointStaysProtected() throws Exception {
        http.perform(get("/error").with(request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            return request;
        }).requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/payments/168/simulate")
                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.path").value("/api/v1/payments/168/simulate"))
                .andExpect(jsonPath("$.trace").doesNotExist());
        http.perform(get("/error").with(customer("alice"))).andExpect(status().isForbidden());
    }

    @Test void concurrentRefundsRecordOneFullRefundForTheOriginalPayment() throws Exception {
        temporary(105);
        when(bookings.authorize(eq(105L), any(), anyString(), any()))
                .thenReturn(new BookingClient.Settlement("CONFIRMED", Instant.now()));
        simulate(105, UUID.randomUUID(), "SUCCESS", "alice").andExpect(status().isCreated());
        var attempt = payments.history(105, "alice").getFirst().id();
        var path = "/internal/payments/attempts/" + attempt + "/refunds/105";
        http.perform(put(path).with(customer("alice"))).andExpect(status().isUnauthorized());
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Void> refund = () -> {
                gate.await();
                http.perform(put(path).header("X-TicketFlow-Payment-Token", paymentToken))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.amountMad").value(25));
                return null;
            };
            var first = pool.submit(refund);
            var second = pool.submit(refund);
            gate.countDown();
            first.get(8, TimeUnit.SECONDS);
            second.get(8, TimeUnit.SECONDS);
        }
        assertThat(sql.sql("select count(*) from simulated_refunds where booking_id = 105")
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test void reportingUsesThePaymentLedgerAndReturnsOnlyTotals() throws Exception {
        temporary(106);
        temporary(107);
        temporary(108);
        when(bookings.authorize(eq(106L), any(), anyString(), any()))
                .thenReturn(new BookingClient.Settlement("CONFIRMED", Instant.now()));
        when(bookings.authorize(eq(108L), any(), anyString(), any()))
                .thenReturn(new BookingClient.Settlement("CONFIRMED", Instant.now()));
        simulate(106, UUID.randomUUID(), "SUCCESS", "alice").andExpect(status().isCreated());
        simulate(107, UUID.randomUUID(), "FAILURE", "alice").andExpect(status().isCreated());
        simulate(108, UUID.randomUUID(), "SUCCESS", "alice").andExpect(status().isCreated());
        var attempt = payments.history(106, "alice").getFirst().id();
        http.perform(put("/internal/payments/attempts/" + attempt + "/refunds/106")
                .header("X-TicketFlow-Payment-Token", paymentToken)).andExpect(status().isOk());
        String path = "/internal/payments/summary";
        http.perform(post(path).with(customer("alice")).contentType(MediaType.APPLICATION_JSON).content("[106]"))
                .andExpect(status().isUnauthorized());
        http.perform(post(path).header("X-TicketFlow-Payment-Token", paymentToken)
                .contentType(MediaType.APPLICATION_JSON).content("[106,106,107]"))
                .andExpect(status().isOk()).andExpect(content().json("{\"grossMad\":25,\"refundedMad\":25}",
                        org.springframework.test.json.JsonCompareMode.STRICT));
    }

    private void temporary(long id) {
        when(bookings.quote(eq(id), eq("alice"), anyString()))
                .thenReturn(new BookingClient.Quote("TEMPORARY", TOTAL, Instant.now().plusSeconds(60)));
    }

    private org.springframework.test.web.servlet.ResultActions simulate(long id, UUID key, String scenario, String owner)
            throws Exception {
        return http.perform(post("/api/v1/payments/{id}/simulate", id).with(customer(owner))
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"scenario\":\"" + scenario + "\"}"));
    }

    private RequestPostProcessor customer(String owner) {
        return jwt().jwt(token -> token.subject(owner)).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
