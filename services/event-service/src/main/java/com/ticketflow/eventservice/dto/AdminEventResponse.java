package com.ticketflow.eventservice.dto;

import com.ticketflow.eventservice.entities.EventStatus;

public record AdminEventResponse(EventResponse event, EventStatus status) {}
