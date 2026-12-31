package com.ticketflow.bookingservice.dto;

import com.ticketflow.bookingservice.persistence.Booking;
import java.util.UUID;

/** Minimal booking summary for Notification Service: no amounts, payment data or lines.
 *  Point-in-time minimal listing: it carries no durable snapshot guarantee. */
public record NotificationBookingSummary(
        UUID bookingId,
        UUID customerId,
        String status
) {
    public static NotificationBookingSummary from(Booking booking) {
        return new NotificationBookingSummary(
                booking.getId(),
                booking.getCustomerId(),
                booking.getStatus()
        );
    }
}
