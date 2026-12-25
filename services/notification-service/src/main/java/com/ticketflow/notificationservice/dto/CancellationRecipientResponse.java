package com.ticketflow.notificationservice.dto;

import java.util.UUID;

/**
 * A single recipient entry from the persistent cancellation recipients list maintained by
 * Booking Service. The list is built atomically before any booking is compensated, so both
 * identifiers always refer to a customer who held a CONFIRMED booking at the time of cancellation.
 *
 * <p>Both fields are mandatory: a null bookingId or customerId makes the entry incomplete
 * and must be treated as a retryable error, never silently skipped.</p>
 */
public record CancellationRecipientResponse(
        UUID bookingId,
        UUID customerId
) {
    public boolean complete() {
        return bookingId != null && customerId != null;
    }
}
