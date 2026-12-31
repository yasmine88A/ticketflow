package com.ticketflow.bookingservice.entities;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.dto.CheckoutResult;
import com.ticketflow.bookingservice.dto.CancellationState;
import com.ticketflow.bookingservice.dto.CheckoutState;
import com.ticketflow.bookingservice.dto.HoldDecision;
import com.ticketflow.bookingservice.dto.HoldDecision.Outcome;
import com.ticketflow.bookingservice.dto.HoldRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long eventId;

    // Nullable for TP reservations: an old row must never acquire an owner implicitly.
    private String ownerSubject;

    private String eventName;
    private UUID idempotencyKey;
    private UUID operationId;
    private Long tierId;

    @Column(length = 100)
    private String tierLabel;

    private Integer quantity;

    @Column(precision = 10, scale = 2)
    private BigDecimal unitPriceMad;

    @Column(precision = 20, scale = 2)
    private BigDecimal totalMad;

    private Instant requestedUntil;
    private Instant expiresAt;
    private Instant nextAttemptAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 24)
    private Outcome outcome;

    private UUID paymentAttemptId;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private CheckoutState checkoutState;

    private Instant checkoutRetryAt;
    private Instant confirmedAt;
    private Instant confirmedEventStart;
    private String confirmedVenue;
    @Column(length = 1600)
    private String confirmedAttendanceNotes;
    private boolean ticketsIssued;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private CancellationState cancellationState;
    private Instant cancellationRetryAt;
    @Column(length = 32)
    private String cancellationRefusal;
    private Instant cancelledAt;
    @Column(precision = 20, scale = 2)
    private BigDecimal refundAmountMad;

    protected Booking() {
    }

    public Booking(Long eventId) {
        this.eventId = eventId;
    }

    public Booking(Long eventId, String ownerSubject, String eventName) {
        this.eventId = eventId;
        this.ownerSubject = ownerSubject;
        this.eventName = eventName;
    }

    public Booking(CreateBookingRequest request, String owner, UUID key, Instant deadline, Instant retryAt) {
        this.eventId = request.eventId();
        this.tierId = request.tierId();
        this.quantity = request.quantity();
        this.ownerSubject = owner;
        this.idempotencyKey = key;
        this.operationId = UUID.randomUUID();
        this.requestedUntil = deadline;
        this.nextAttemptAt = retryAt;
        this.outcome = Outcome.PENDING;
    }

    public HoldRequest holdRequest() {
        return new HoldRequest(eventId, tierId, quantity, requestedUntil);
    }

    public boolean matches(CreateBookingRequest request) {
        return eventId.equals(request.eventId()) && tierId.equals(request.tierId())
                && quantity.equals(request.quantity());
    }

    public void apply(HoldDecision decision) {
        outcome = decision.outcome();
        eventName = decision.eventName();
        tierLabel = decision.tierLabel();
        unitPriceMad = decision.unitPriceMad();
        totalMad = decision.totalMad();
        expiresAt = decision.expiresAt();
        nextAttemptAt = null;
    }

    public void retryAt(Instant time) { nextAttemptAt = time; }
    public void beginCheckout(UUID paymentId, Instant retryAt) {
        paymentAttemptId = paymentId;
        checkoutState = CheckoutState.PENDING;
        checkoutRetryAt = retryAt;
    }

    public void completeCheckout(CheckoutResult result, Instant now) {
        checkoutState = result.status();
        confirmedAt = result.confirmedAt();
        confirmedEventStart = result.eventStartsAt();
        confirmedVenue = result.venue();
        confirmedAttendanceNotes = result.attendanceNotes();
        checkoutRetryAt = checkoutState == CheckoutState.CONFIRMED ? now : null;
    }

    public void markTicketsIssued() {
        ticketsIssued = true;
        checkoutRetryAt = null;
    }

    public void retryCheckoutAt(Instant time) { checkoutRetryAt = time; }

    public void requestCancellation(Instant retryAt) {
        progressCancellation(CancellationState.REQUESTED, retryAt);
        checkoutRetryAt = null;
    }

    public void progressCancellation(CancellationState next, Instant retryAt) {
        cancellationState = next;
        cancellationRetryAt = retryAt;
    }

    public void refuseCancellation(String reason, Instant now) {
        progressCancellation(CancellationState.REFUSED, null);
        cancellationRefusal = reason;
        if (checkoutState == CheckoutState.CONFIRMED && !ticketsIssued) checkoutRetryAt = now;
    }

    public void recordRefund(BigDecimal amount) { refundAmountMad = amount; }

    public void completeCancellation(Instant now) {
        progressCancellation(CancellationState.CANCELLED, null);
        cancelledAt = now;
    }

    public boolean cancellationBlocksCheckout() {
        return cancellationState != null && cancellationState != CancellationState.REFUSED;
    }

    public CancellationState getCancellationState() { return cancellationState; }
    public String getCancellationRefusal() { return cancellationRefusal; }
    public Instant getCancelledAt() { return cancelledAt; }
    public BigDecimal getRefundAmountMad() { return refundAmountMad; }
    public UUID getPaymentAttemptId() { return paymentAttemptId; }
    public CheckoutState getCheckoutState() { return checkoutState; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getConfirmedEventStart() { return confirmedEventStart; }
    public String getConfirmedVenue() { return confirmedVenue; }
    public String getConfirmedAttendanceNotes() { return confirmedAttendanceNotes; }
    public boolean isTicketsIssued() { return ticketsIssued; }
    public UUID getOperationId() { return operationId; }
    public Long getTierId() { return tierId; }
    public String getTierLabel() { return tierLabel; }
    public Integer getQuantity() { return quantity; }
    public BigDecimal getUnitPriceMad() { return unitPriceMad; }
    public BigDecimal getTotalMad() { return totalMad; }
    public Instant getExpiresAt() { return expiresAt; }
    public Outcome getOutcome() { return outcome; }

    public boolean visible() {
        return outcome == null || outcome == Outcome.HELD || outcome == Outcome.PENDING;
    }

    public String getOwnerSubject() { return ownerSubject; }

    public String getEventName() { return eventName; }

    public Long getId() {
        return id;
    }

    public Long getEventId() {
        return eventId;
    }
}
