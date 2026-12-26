package com.ticketflow.ticketservice.event.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record BookingConfirmedPayload(
        UUID bookingId,
        UUID customerId,
        UUID eventId,
        BigDecimal totalAmount,
        String currency,
        List<BookingLine> lines
) {
}