package com.ticketflow.ticketservice.event;

import com.ticketflow.ticketservice.event.dto.BookingConfirmedPayload;

import java.time.Instant;
import java.util.UUID;

public record BookingConfirmedEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        UUID aggregateId,
        String correlationId,
        BookingConfirmedPayload payload
) {
}
