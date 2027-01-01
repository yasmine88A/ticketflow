package com.ticketflow.bookingservice;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.clients.PaymentClient;
import com.ticketflow.bookingservice.clients.TicketClient;
import com.ticketflow.bookingservice.dto.*;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import com.ticketflow.bookingservice.services.CancellationService;
import com.ticketflow.bookingservice.services.CheckoutService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "ticketflow.cancellation.enabled=true",
        "TICKETFLOW_REPORT_TOKEN=internal-report-test-only-credential"
})
@AutoConfigureMockMvc
class CancellationServiceTests {
    private static final BigDecimal TOTAL = new BigDecimal("25.00");
    @Autowired CancellationService cancellation;
    @Autowired CheckoutService checkout;
    @Autowired BookingRepository bookings;
    @Autowired MockMvc http;
    @MockitoBean EventClient events;
    @MockitoBean PaymentClient payments;
    @MockitoBean TicketClient tickets;

    @Test void unpaidCancellationBlocksLateAuthorizationAndKeepsAReplayableBooking() {
        var booking = temporary();
        assertThatThrownBy(() -> cancellation.request(booking.getId(), "bob"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        when(events.authorizeCancellation(eq(booking.getOperationId()), eq(false), anyString()))
                .thenReturn(new EventClient.CancellationDecision("AUTHORIZED"));
        assertThat(cancellation.request(booking.getId(), "alice").booking().status()).isEqualTo("CANCELLING");
        assertThat(checkout.authorize(booking.getId(), UUID.randomUUID(), "alice", TOTAL).status()).isEqualTo(CheckoutState.CONFLICT);
        cancellation.advance(reload(booking));
        assertThat(cancellation.request(booking.getId(), "alice").booking().status()).isEqualTo("CANCELLED");
        verify(events).releaseCancellation(eq(booking.getOperationId()), anyString());
        verifyNoInteractions(tickets, payments);
    }

    @Test void completedPaymentMustBeReconciledBeforeTheCancellationCanStart() {
        var booking = temporary();
        var payment = UUID.randomUUID();
        when(events.confirm(eq(booking.getOperationId()), eq(payment), anyString())).thenThrow(lostResponse());
        assertThat(checkout.authorize(booking.getId(), payment, "alice", TOTAL).status()).isEqualTo(CheckoutState.PENDING);
        assertThatThrownBy(() -> cancellation.request(booking.getId(), "alice"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(reload(booking).getCancellationState()).isNull();
        verify(events, never()).authorizeCancellation(any(), anyBoolean(), anyString());
    }

    @Test void resumesAfterRefundAndReleaseResponsesAreLost() {
        var booking = temporary();
        var attempt = UUID.randomUUID();
        var now = Instant.now();
        when(events.confirm(eq(booking.getOperationId()), eq(attempt), anyString()))
                .thenReturn(new CheckoutResult(CheckoutState.CONFIRMED, now, now.plusSeconds(600), "Rabat"));
        checkout.authorize(booking.getId(), attempt, "alice", TOTAL);
        when(events.authorizeCancellation(eq(booking.getOperationId()), eq(true), anyString()))
                .thenReturn(new EventClient.CancellationDecision("AUTHORIZED"));
        when(payments.refund(eq(attempt), eq(booking.getId()), anyString())).thenThrow(lostResponse())
                .thenReturn(new PaymentClient.Refund(TOTAL));
        doThrow(lostResponse()).doNothing().when(events).releaseCancellation(eq(booking.getOperationId()), anyString());

        assertThat(cancellation.request(booking.getId(), "alice").booking().cancellationStage()).isEqualTo(CancellationState.INVALIDATING);
        cancellation.advance(reload(booking));
        cancellation.advance(reload(booking));
        assertThat(reload(booking).getCancellationState()).isEqualTo(CancellationState.REFUNDING);
        verify(tickets).invalidate(eq(booking.getId()), anyString());
        verify(events, never()).releaseCancellation(any(), anyString());

        cancellation.advance(reload(booking));
        cancellation.advance(reload(booking));
        assertThat(reload(booking).getCancellationState()).isEqualTo(CancellationState.RELEASING);
        cancellation.advance(reload(booking));
        var finished = cancellation.request(booking.getId(), "alice").booking();
        assertThat(finished.status()).isEqualTo("CANCELLED");
        assertThat(finished.refundAmountMad()).isEqualByComparingTo(TOTAL);
        verify(payments, times(2)).refund(eq(attempt), eq(booking.getId()), anyString());
        verify(events, times(2)).releaseCancellation(eq(booking.getOperationId()), anyString());
    }

    @Test void reportingCountsStatusesAndLooksUpOnlyPaymentsOfTheRequestedEvent() throws Exception {
        long event = 50701L;
        var now = Instant.now();
        var paid = temporary(event, now.plusSeconds(60));
        paid.beginCheckout(UUID.randomUUID(), now);
        paid.completeCheckout(new CheckoutResult(CheckoutState.CONFIRMED, now, now.plusSeconds(600), "Rabat"), now);
        paid.markTicketsIssued();
        paid.completeCancellation(now);
        bookings.saveAndFlush(paid);
        temporary(event, now.plusSeconds(60));
        temporary(event, now.minusSeconds(60));
        bookings.saveAndFlush(new Booking(event));
        temporary(event + 1, now.plusSeconds(60));
        when(payments.totals(eq(List.of(paid.getId())), anyString()))
                .thenReturn(new PaymentClient.Totals(TOTAL, TOTAL)).thenThrow(lostResponse());

        String path = "/internal/reports/events/" + event;
        http.perform(get(path).param("asOf", now.toString())).andExpect(status().isUnauthorized());
        var authorized = get(path).param("asOf", now.toString())
                .header("X-TicketFlow-Report-Token", "internal-report-test-only-credential");
        http.perform(authorized).andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationsByStatus.CANCELLED").value(1))
                .andExpect(jsonPath("$.reservationsByStatus.TEMPORARY").value(1))
                .andExpect(jsonPath("$.reservationsByStatus.EXPIRED").value(1))
                .andExpect(jsonPath("$.reservationsByStatus.HISTORICAL").value(1))
                .andExpect(jsonPath("$.grossMad").value(25)).andExpect(jsonPath("$.refundedMad").value(25))
                .andExpect(jsonPath("$.ownerSubject").doesNotExist());
        http.perform(authorized).andExpect(status().isServiceUnavailable());
    }

    private Booking temporary() {
        var now = Instant.now();
        return temporary(1L, now.plusSeconds(60));
    }

    private Booking temporary(long event, Instant expiresAt) {
        var booking = new Booking(new CreateBookingRequest(event, 1L, 2), "alice", UUID.randomUUID(), expiresAt, Instant.now());
        booking.apply(new HoldDecision(HoldDecision.Outcome.HELD, "Atelier", "Standard",
                new BigDecimal("12.50"), TOTAL, expiresAt));
        return bookings.saveAndFlush(booking);
    }

    private Booking reload(Booking booking) {
        return bookings.findById(booking.getId()).orElseThrow();
    }

    private static NoFallbackAvailableException lostResponse() {
        return new NoFallbackAvailableException("Accusé de réception perdu", new IllegalStateException());
    }
}
