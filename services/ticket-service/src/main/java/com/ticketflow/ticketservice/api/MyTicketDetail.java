package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.entity.TicketStatus;
import java.time.Instant;
import java.util.UUID;

public record MyTicketDetail(
        UUID ticketId,
        UUID bookingId,
        UUID bookingLineId,
        int unitIndex,
        UUID eventId,
        TicketStatus status,
        Instant issuedAt,
        String controlCode
) {
}
