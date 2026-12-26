package com.ticketflow.ticketservice.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BookingCancelledEvent(UUID eventId, String eventType, int schemaVersion,
                                    Instant occurredAt, UUID aggregateId, Payload payload) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(UUID bookingId, String status) {
    }
}
