package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.entity.TicketStatus;

import java.time.Instant;
import java.util.UUID;

public record TicketSummary(UUID ticketId, UUID bookingId, UUID eventId,
                            TicketStatus status, Instant issuedAt) {
}
