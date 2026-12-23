package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import feign.FeignException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Authorized adapter over the Booking internal snapshot contract. A 404 means the booking is
 * unknown: callers treat it as "not confirmed", never as a retryable failure. Any other HTTP
 * failure (401, 403, 5xx, timeout, connectivity) or an incomplete response is reported as a
 * bounded retryable error, and the booking is never considered confirmed while Booking is
 * unavailable. Messages deliberately never embed Booking response bodies or tokens.
 */
@Component
@ConditionalOnProperty(name = "notification.booking.enabled", havingValue = "true")
public class BookingNotificationLookup {

    private final BookingNotificationClient bookingClient;

    public BookingNotificationLookup(BookingNotificationClient bookingClient) {
        this.bookingClient = bookingClient;
    }

    public Optional<BookingNotificationSnapshotResponse> findSnapshot(UUID bookingId) {
        BookingNotificationSnapshotResponse snapshot;
        try {
            snapshot = bookingClient.findNotificationSnapshot(bookingId);
        } catch (FeignException failure) {
            // A 404 is terminal (unknown booking); every other status, timeout or
            // connectivity failure stays retryable and must never imply confirmation.
            if (failure.status() == 404) {
                return Optional.empty();
            }
            throw new IllegalStateException("Booking notification snapshot lookup failed");
        }
        if (snapshot == null || !snapshot.complete()) {
            throw new IllegalStateException("Booking notification snapshot response is incomplete");
        }
        if (!bookingId.equals(snapshot.bookingId())) {
            throw new IllegalStateException("Booking notification snapshot does not match the requested booking");
        }
        return Optional.of(snapshot);
    }

    public boolean confirmedBooking(UUID bookingId) {
        return findSnapshot(bookingId)
                .map(BookingNotificationSnapshotResponse::confirmedBooking)
                .orElse(false);
    }
}
