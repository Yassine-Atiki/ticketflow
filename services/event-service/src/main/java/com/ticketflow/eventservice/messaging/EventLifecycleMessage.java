package com.ticketflow.eventservice.messaging;

import java.time.Instant;
import java.util.UUID;

public record EventLifecycleMessage(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        UUID aggregateId,
        String correlationId,
        Payload payload
) {
    public record Payload(String status) {
    }
}