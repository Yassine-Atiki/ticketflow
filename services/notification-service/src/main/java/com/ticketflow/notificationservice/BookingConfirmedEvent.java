package com.ticketflow.notificationservice;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BookingConfirmedEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        UUID aggregateId,
        Payload payload
) {
    public BookingConfirmedEvent {
        if (eventId == null || !"BookingConfirmed".equals(eventType) || schemaVersion != 1
                || payload == null || payload.bookingId() == null || payload.customerId() == null
                || !payload.bookingId().equals(aggregateId)) {
            throw new IllegalArgumentException("Invalid BookingConfirmed event");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(UUID bookingId, UUID customerId) {}
}
