package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse;
import com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse;
import feign.FeignException;
import java.util.List;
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

    /**
     * Reads one page of the CONFIRMED bookings of an event over the validated contract.
     * The result is a point-in-time listing, never a durable snapshot: callers must persist
     * their own deduplicated records and revalidate each booking before acting, and no
     * notification or compensation is triggered here. HTTP or timeout failures never imply
     * that no booking exists: they stay retryable bounded errors.
     */
    public List<NotificationBookingSummaryResponse> confirmedBookings(
            UUID eventId, int page, int size
    ) {
        return confirmedBookingsPage(eventId, page, size).content();
    }

    public NotificationEventBookingsPageResponse confirmedBookingsPage(
            UUID eventId, int page, int size
    ) {
        if (eventId == null || page < 0 || size < 1 || size > 50) {
            throw new IllegalArgumentException("Invalid Booking event bookings request");
        }
        NotificationEventBookingsPageResponse response;
        try {
            response = bookingClient.listEventBookings(eventId, "CONFIRMED", page, size);
        } catch (FeignException failure) {
            throw new IllegalStateException("Booking event bookings lookup failed");
        }
        if (response == null || !response.complete()) {
            throw new IllegalStateException("Booking event bookings response is incomplete");
        }
        if (!response.consistentWith(page, size)) {
            throw new IllegalStateException("Booking event bookings response is inconsistent");
        }
        for (var summary : response.content()) {
            if (summary == null || !summary.complete()) {
                throw new IllegalStateException("Booking event bookings response is incomplete");
            }
            if (!summary.confirmedStatus()) {
                throw new IllegalStateException(
                        "Booking event bookings response contains an unexpected booking status");
            }
        }
        var bookingIds = new java.util.HashSet<UUID>();
        for (var summary : response.content()) {
            if (!bookingIds.add(summary.bookingId())) {
                throw new IllegalStateException(
                        "Booking event bookings response contains a duplicate booking");
            }
        }
        return new NotificationEventBookingsPageResponse(
                List.copyOf(response.content()),
                response.page(),
                response.size(),
                response.totalElements(),
                response.totalPages()
        );
    }
}
