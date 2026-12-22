package com.ticketflow.ticketservice.event.dto;

import java.util.UUID;

public record BookingLine(
        UUID bookingLineId,
        UUID ticketTierId,
        int quantity
) {
}