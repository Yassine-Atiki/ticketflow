package com.ticketflow.notificationservice.dto;

import java.util.UUID;

/**
 * Minimal booking summary received over the internal Booking contract: identifiers and status
 * only. A missing identifier or status makes the response incomplete, and only the CONFIRMED
 * status is expected on this listing. Carries no durable snapshot guarantee.
 */
public record NotificationBookingSummaryResponse(
        UUID bookingId,
        UUID customerId,
        String status
) {
    public boolean complete() {
        return bookingId != null
                && customerId != null
                && status != null
                && !status.isBlank();
    }

    public boolean confirmedStatus() {
        return "CONFIRMED".equals(status);
    }
}
