package com.ticketflow.eventservice;

import com.ticketflow.eventservice.dto.EventDetails;
import com.ticketflow.eventservice.dto.HoldDecision.Outcome;
import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.dto.TierInput;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.services.EventService;
import com.ticketflow.eventservice.services.InventoryService;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest
class InventoryConcurrencyTests {
    private static final Instant START = Instant.parse("2026-12-10T12:00:00Z");
    @Autowired EventService events;
    @Autowired InventoryService inventory;
    @MockitoBean Clock clock;

    @BeforeEach void setTime() {
        when(clock.instant()).thenReturn(START);
    }

    @Test void concurrentBuyersRaceForTheLastPlaceAndExpiryReleasesItOnlyOnce() throws Exception {
        long event = create(1);
        long tier = events.response(events.get(event)).tiers().getFirst().id();
        var until = START.plusSeconds(10);
        var request = new HoldRequest(event, tier, 1, until);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID winner;
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var alice = pool.submit(() -> { gate.await(); return inventory.hold(aliceId, request); });
            var bob = pool.submit(() -> { gate.await(); return inventory.hold(bobId, request); });
            gate.countDown();
            var a = alice.get(8, TimeUnit.SECONDS);
            var b = bob.get(8, TimeUnit.SECONDS);
            assertThat(List.of(a.outcome(), b.outcome())).containsExactlyInAnyOrder(Outcome.HELD, Outcome.SOLD_OUT);
            assertThat(inventory.hold(aliceId, request)).isEqualTo(a);
            assertThat(inventory.hold(bobId, request)).isEqualTo(b);
            winner = a.outcome() == Outcome.HELD ? aliceId : bobId;
        }
        assertThat(events.response(events.get(event)).availability()).isEqualTo("SOLD_OUT");
        when(clock.instant()).thenReturn(until);
        assertThat(inventory.activeQuantity(event, until)).isZero();
        assertThat(inventory.activeQuantity(event, until)).isZero();
        assertThat(events.response(events.get(event)).tiers().getFirst().available()).isEqualTo(1);
        assertThat(inventory.hold(UUID.randomUUID(), request).outcome()).isEqualTo(Outcome.EXPIRED);
        var next = new HoldRequest(event, tier, 1, until.plusSeconds(100));
        assertThat(inventory.hold(UUID.randomUUID(), next).outcome()).isEqualTo(Outcome.HELD);
        assertThat(inventory.hold(UUID.randomUUID(), next).outcome()).isEqualTo(Outcome.SOLD_OUT);
        assertThat(inventory.confirm(winner, UUID.randomUUID()).status()).isEqualTo("EXPIRED");
    }

    @Test void concurrentPaymentAttemptsConsumeTheHoldOnlyOnceAndReplayAfterExpiry() throws Exception {
        long event = create(1);
        long tier = events.response(events.get(event)).tiers().getFirst().id();
        var until = START.plusSeconds(10);
        var operation = UUID.randomUUID();
        assertThat(inventory.hold(operation, new HoldRequest(event, tier, 1, until)).outcome()).isEqualTo(Outcome.HELD);
        events.changeStatus(event, EventStatus.DRAFT, administrator());
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var alice = pool.submit(() -> { gate.await(); return inventory.confirm(operation, first); });
            var replay = pool.submit(() -> { gate.await(); return inventory.confirm(operation, second); });
            gate.countDown();
            var a = alice.get(8, TimeUnit.SECONDS);
            var b = replay.get(8, TimeUnit.SECONDS);
            assertThat(List.of(a.status(), b.status())).containsExactlyInAnyOrder("CONFIRMED", "CONFLICT");
            when(clock.instant()).thenReturn(until);
            assertThat(inventory.confirm(operation, a.confirmedAt() != null ? first : second))
                    .isEqualTo(a.confirmedAt() != null ? a : b);
        }
        assertThat(inventory.activeQuantity(event, until)).isEqualTo(1);
        events.changeStatus(event, EventStatus.PUBLISHED, administrator());
        assertThat(events.response(events.get(event)).tiers().getFirst().available()).isZero();
        assertThat(inventory.hold(UUID.randomUUID(), new HoldRequest(event, tier, 1, until.plusSeconds(30))).outcome())
                .isEqualTo(Outcome.SOLD_OUT);
    }

    @Test void pricesAreFrozenAndUnpublishingOrClosingDoesNotReleaseAnActiveHold() {
        long event = create(4);
        long tier = events.response(events.get(event)).tiers().getFirst().id();
        var request = new HoldRequest(event, tier, 2, START.plusSeconds(60));
        var operation = UUID.randomUUID();
        assertThat(inventory.hold(UUID.randomUUID(), new HoldRequest(event, tier, 3, request.requestedUntil())).outcome())
                .isEqualTo(Outcome.ORDER_LIMIT);
        var held = inventory.hold(operation, request);
        assertThat(held.totalMad()).isEqualByComparingTo("25.00");
        events.changeStatus(event, EventStatus.DRAFT, administrator());
        assertThat(inventory.hold(UUID.randomUUID(), request).outcome()).isEqualTo(Outcome.NOT_FOUND);
        assertThatThrownBy(() -> events.updateDraft(event, details(1), administrator())).isInstanceOf(ResponseStatusException.class);
        events.changeStatus(event, EventStatus.PUBLISHED, administrator());
        events.changeStatus(event, EventStatus.CLOSED, administrator());
        assertThat(inventory.activeQuantity(event, START)).isEqualTo(2);
        assertThat(inventory.hold(operation, request)).isEqualTo(held);
        assertThatThrownBy(() -> events.changeStatus(event, EventStatus.PUBLISHED, administrator())).isInstanceOf(ResponseStatusException.class);
    }

    @Test void salesStopAtEventStartAndHoldCannotOutliveIt() {
        long event = create(2);
        long tier = events.response(events.get(event)).tiers().getFirst().id();
        var request = new HoldRequest(event, tier, 1, START.plusSeconds(7200));
        assertThat(inventory.hold(UUID.randomUUID(), request).expiresAt()).isEqualTo(START.plusSeconds(3600));
        when(clock.instant()).thenReturn(START.plusSeconds(3600));
        assertThat(inventory.hold(UUID.randomUUID(), request).outcome()).isEqualTo(Outcome.SALES_CLOSED);
    }

    @Test void paymentAndUnpaidCancellationCompeteForTheSameAllocation() throws Exception {
        var event = create(1);
        var tier = events.response(events.get(event)).tiers().getFirst().id();
        var operation = UUID.randomUUID();
        var request = new HoldRequest(event, tier, 1, START.plusSeconds(60));
        assertThat(inventory.hold(operation, request).outcome()).isEqualTo(Outcome.HELD);
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var payment = pool.submit(() -> { gate.await(); return inventory.confirm(operation, UUID.randomUUID()).status(); });
            var cancellation = pool.submit(() -> { gate.await(); return inventory.authorizeCancellation(operation, false).status(); });
            gate.countDown();
            var paid = payment.get(8, TimeUnit.SECONDS);
            var cancelled = cancellation.get(8, TimeUnit.SECONDS);
            if ("CONFIRMED".equals(paid)) {
                assertThat(cancelled).isEqualTo("CONFLICT");
                assertThat(inventory.authorizeCancellation(operation, true).status()).isEqualTo("AUTHORIZED");
            } else {
                assertThat(paid).isEqualTo("CONFLICT");
                assertThat(cancelled).isEqualTo("AUTHORIZED");
            }
        }
        assertThat(inventory.activeQuantity(event, START)).isEqualTo(1);
        inventory.releaseCancellation(operation);
        assertThat(inventory.hold(UUID.randomUUID(), request).outcome()).isEqualTo(Outcome.HELD);
        inventory.releaseCancellation(operation);
        assertThat(inventory.hold(UUID.randomUUID(), request).outcome()).isEqualTo(Outcome.SOLD_OUT);
    }

    @Test void policyRefusesAfterStartButAnAuthorizedCancellationCanStillFinish() {
        var event = create(2);
        var tier = events.response(events.get(event)).tiers().getFirst().id();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var request = new HoldRequest(event, tier, 1, START.plusSeconds(60));
        inventory.hold(first, request);
        inventory.hold(second, request);
        inventory.confirm(first, UUID.randomUUID());
        inventory.confirm(second, UUID.randomUUID());
        assertThat(inventory.authorizeCancellation(first, true).status()).isEqualTo("AUTHORIZED");
        var cutOff = START.plusSeconds(3600);
        when(clock.instant()).thenReturn(cutOff);
        assertThat(inventory.authorizeCancellation(second, true).status()).isEqualTo("CUTOFF_PASSED");
        assertThat(inventory.authorizeCancellation(first, true).status()).isEqualTo("AUTHORIZED");
        assertThat(inventory.activeQuantity(event, cutOff)).isEqualTo(2);
        inventory.releaseCancellation(first);
        assertThat(inventory.activeQuantity(event, cutOff)).isEqualTo(1);
    }

    private long create(int capacity) {
        var event = events.createDraft(details(capacity), administrator());
        return events.changeStatus(event.getId(), EventStatus.PUBLISHED, administrator()).getId();
    }

    private EventService.ManagementScope administrator() {
        return new EventService.ManagementScope(true, "inventory-test");
    }

    private EventDetails details(int capacity) {
        var places = BigDecimal.valueOf(capacity);
        return new EventDetails("Atelier", "Test inventaire", START.plusSeconds(3600).atOffset(ZoneOffset.UTC),
                "Salle", "Atelier", places,
                List.of(new TierInput("Standard", new BigDecimal("12.50"), places, BigDecimal.valueOf(Math.min(2, capacity)))));
    }
}
