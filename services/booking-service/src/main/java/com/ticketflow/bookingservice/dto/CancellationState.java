package com.ticketflow.bookingservice.dto;

public enum CancellationState {
    REQUESTED, INVALIDATING, REFUNDING, RELEASING, CANCELLED, REFUSED;

    public boolean inProgress() {
        return this != CANCELLED && this != REFUSED;
    }
}
