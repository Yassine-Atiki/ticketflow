package com.ticketflow.ticketservice.event;

import java.time.Instant;
import java.util.UUID;

public record BookingCancelledEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        UUID aggregateId,
        Payload payload
) {
    public record Payload(
            UUID bookingId,
            UUID customerId,
            UUID eventId,
            String status
    ) {}
}
