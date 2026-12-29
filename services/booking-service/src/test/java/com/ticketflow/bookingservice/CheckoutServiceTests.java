package com.ticketflow.bookingservice;

import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.clients.TicketClient;
import com.ticketflow.bookingservice.dto.CheckoutResult;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.dto.HoldDecision;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import com.ticketflow.bookingservice.services.CheckoutService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "TICKETFLOW_TICKET_TOKEN=fixture-for-test-ticket-identity-only")
class CheckoutServiceTests {
    private static final BigDecimal TOTAL = new BigDecimal("25.00");
    @Autowired CheckoutService checkout;
    @Autowired BookingRepository bookings;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean EventClient events;
    @MockitoBean TicketClient tickets;

    @Test void resumesConfirmationAndIssuanceWithThePersistedIdentityAfterAmbiguousResponses() {
        var held = temporary();
        var attempt = UUID.randomUUID();
        var confirmedAt = Instant.parse("2026-12-08T12:00:00Z");
        var decision = new CheckoutResult(CheckoutState.CONFIRMED, confirmedAt, confirmedAt.plusSeconds(600), "Rabat");
        when(events.confirm(eq(held.getOperationId()), eq(attempt), anyString()))
                .thenThrow(unavailable()).thenReturn(decision);
        when(tickets.issue(eq(held.getId()), anyString(), any())).thenThrow(unavailable())
                .thenReturn(new TicketClient.Issued(2));

        assertThat(checkout.authorize(held.getId(), attempt, "alice", TOTAL).status()).isEqualTo(CheckoutState.PENDING);
        assertThat(reload(held).getPaymentAttemptId()).isEqualTo(attempt);
        assertThat(checkout.authorize(held.getId(), UUID.randomUUID(), "alice", TOTAL).status()).isEqualTo(CheckoutState.CONFLICT);
        checkout.recover(reload(held));
        assertThat(checkout.quote(held.getId(), "alice").status()).isEqualTo("CONFIRMED");
        assertThat(reload(held).isTicketsIssued()).isFalse();
        checkout.recover(reload(held));
        checkout.recover(reload(held));
        assertThat(reload(held).isTicketsIssued()).isTrue();
        assertThat(outboxCount(held)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select correlation_id from booking_confirmation_outbox where booking_id = ?",
                UUID.class, held.getId())).isEqualTo(held.getOperationId());
        var snapshots = ArgumentCaptor.forClass(TicketClient.IssueRequest.class);
        verify(tickets, times(2)).issue(eq(held.getId()), anyString(), snapshots.capture());
        assertThat(snapshots.getAllValues()).containsOnly(snapshots.getValue());
        assertThat(snapshots.getValue().confirmedAt()).isEqualTo(confirmedAt);
        verify(events, times(2)).confirm(eq(held.getOperationId()), eq(attempt), anyString());
    }

    @Test void wrongOwnerOrTotalCannotBindAnAttemptAndExpiredInventoryCannotIssueTickets() {
        var held = temporary();
        var attempt = UUID.randomUUID();
        assertThatThrownBy(() -> checkout.authorize(held.getId(), attempt, "bob", TOTAL))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> checkout.authorize(held.getId(), attempt, "alice", BigDecimal.ONE))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(reload(held).getPaymentAttemptId()).isNull();
        verifyNoInteractions(events);
        when(events.confirm(eq(held.getOperationId()), eq(attempt), anyString()))
                .thenReturn(new CheckoutResult(CheckoutState.EXPIRED, null, null, null));
        assertThat(checkout.authorize(held.getId(), attempt, "alice", TOTAL).status()).isEqualTo(CheckoutState.EXPIRED);
        assertThat(checkout.quote(held.getId(), "alice").status()).isEqualTo("EXPIRED");
        checkout.recover(reload(held));
        verifyNoInteractions(tickets);
        assertThat(outboxCount(held)).isZero();
    }

    private int outboxCount(Booking booking) {
        return jdbc.queryForObject("select count(*) from booking_confirmation_outbox where booking_id = ?",
                Integer.class, booking.getId());
    }

    private Booking temporary() {
        var now = Instant.now();
        var row = new Booking(new CreateBookingRequest(1L, 1L, 2), "alice", UUID.randomUUID(), now.plusSeconds(60), now);
        row.apply(new HoldDecision(HoldDecision.Outcome.HELD, "Atelier", "Standard",
                new BigDecimal("12.50"), TOTAL, now.plusSeconds(60)));
        return bookings.saveAndFlush(row);
    }

    private Booking reload(Booking row) {
        return bookings.findById(row.getId()).orElseThrow();
    }

    private NoFallbackAvailableException unavailable() {
        return new NoFallbackAvailableException("Réponse perdue", new IllegalStateException());
    }
}
