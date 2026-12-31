package com.ticketflow.notificationservice.dto;

import java.util.UUID;

/**
 * Minimal Booking snapshot received over the internal M2M contract. Booking owns this data:
 * nothing beyond these four fields may be relied upon, and a missing status never implies a
 * confirmed booking. Failures keep reminder and change deliveries pending or skipped, never sent.
 */
public record BookingNotificationSnapshotResponse(
        UUID bookingId,
        UUID customerId,
        UUID eventId,
        String status
) {
    public boolean complete() {
        return bookingId != null
                && customerId != null
                && eventId != null
                && status != null
                && !status.isBlank();
    }

    public boolean confirmedBooking() {
        return complete() && "CONFIRMED".equals(status);
    }
}
