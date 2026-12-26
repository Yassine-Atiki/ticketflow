package com.ticketflow.notificationservice.dto;

import java.util.List;

/**
 * Paginated Booking listing received over the internal M2M contract. This is a point-in-time
 * read, not a durable snapshot of the affected bookings: nothing here authorizes treating the
 * listing as retained state, and no automatic notification or compensation may derive from it.
 */
public record NotificationEventBookingsPageResponse(
        List<NotificationBookingSummaryResponse> content,
        Integer page,
        Integer size,
        Long totalElements,
        Integer totalPages
) {
    public boolean complete() {
        return content != null
                && page != null
                && size != null
                && totalElements != null
                && totalPages != null;
    }

    /** Checks the page metadata against the request that produced it. */
    public boolean consistentWith(int requestedPage, int requestedSize) {
        if (!complete()) {
            return false;
        }
        if (page != requestedPage || size != requestedSize) {
            return false;
        }
        if (page < 0 || size < 1 || size > 50
                || totalElements < 0 || totalPages < 0
                || content.size() > size) {
            return false;
        }

        long expectedTotalPages = totalElements / size
                + (totalElements % size == 0 ? 0 : 1);

        if (totalPages != expectedTotalPages) {
            return false;
        }

        if (totalElements == 0) {
            return content.isEmpty() && page == 0;
        }

        if (page >= totalPages) {
            return false;
        }

        long offset = (long) page * size;
        long expectedContentSize = Math.min(
                (long) size, totalElements - offset
        );

        return content.size() == expectedContentSize;
    }
}
