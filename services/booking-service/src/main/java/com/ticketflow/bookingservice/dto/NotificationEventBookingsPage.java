package com.ticketflow.bookingservice.dto;

import com.ticketflow.bookingservice.persistence.Booking;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Minimal paginated listing exposed to Notification Service over the internal M2M contract:
 * identifiers and status only, for the bookings of one event. This listing is a read at a
 * point in time, not a durable snapshot of the affected bookings: consumers must persist their
 * own deduplicated records before any cancellation or compensation changes the statuses.
 */
public record NotificationEventBookingsPage(
        List<NotificationBookingSummary> content,
        int page,
        int size,
        long totalElements,
        long totalPages
) {
    public static NotificationEventBookingsPage from(Page<Booking> bookings) {
        return new NotificationEventBookingsPage(
                bookings.getContent().stream().map(NotificationBookingSummary::from).toList(),
                bookings.getNumber(),
                bookings.getSize(),
                bookings.getTotalElements(),
                bookings.getTotalPages()
        );
    }
}
