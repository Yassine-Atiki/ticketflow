package com.ticketflow.ticketservice.event;

import java.time.Instant;
import java.util.UUID;

// Proposition de contrat : à valider avec les services consommateurs.
public record TicketIssuedEvent(UUID eventId, String eventType, int schemaVersion,
                                Instant occurredAt, UUID aggregateId, String correlationId,
                                Payload payload) {
    public record Payload(UUID ticketId, UUID bookingId) { }
}
