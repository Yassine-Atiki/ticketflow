package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.entity.TicketStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record TicketSummary(UUID ticketId, UUID bookingId, @JsonInclude(JsonInclude.Include.NON_NULL) UUID eventId,
                            TicketStatus status, Instant issuedAt) {
}
