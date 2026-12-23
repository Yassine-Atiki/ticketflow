package com.ticketflow.eventservice.dto;

import java.util.List;
import java.util.UUID;

public record CapacityResponse(
        UUID bookingId, UUID eventId, String status, List<Line> lines
) {
    public record Line(UUID ticketTierId, int quantity, int availableCapacity) {
    }
}
