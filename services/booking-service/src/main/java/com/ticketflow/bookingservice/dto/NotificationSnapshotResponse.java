package com.ticketflow.bookingservice.dto;

import com.ticketflow.bookingservice.persistence.Booking;
import java.util.UUID;

/**
 * Minimal snapshot exposed to Notification Service over the internal M2M contract:
 * identifiers and status only. Amounts, payment references, cancellation reasons
 * and booking lines are deliberately never serialized here.
 */
public record NotificationSnapshotResponse(
        UUID bookingId,
        UUID customerId,
        UUID eventId,
        String status
) {
    public static NotificationSnapshotResponse from(Booking booking) {
        return new NotificationSnapshotResponse(
                booking.getId(),
                booking.getCustomerId(),
                booking.getEventId(),
                booking.getStatus()
        );
    }
}
