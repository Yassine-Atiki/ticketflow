package com.ticketflow.notificationservice.dto;

import java.util.List;
import java.util.UUID;

/**
 * Paginated response from the Booking internal endpoint:
 * GET /api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients
 *
 * <p>Returned only when the cancellation is COMPLETED. All envelope fields are mandatory.
 * The page is 0-indexed and size is capped at 50 by Booking Service.</p>
 *
 * <p>This list is durable: it was built atomically before bookings were compensated and
 * never reflects the current booking state. It is the authoritative source for recipients
 * of a cancellation notification.</p>
 */
public record CancellationRecipientsPageResponse(
        UUID cancellationId,
        UUID eventId,
        List<CancellationRecipientResponse> content,
        Integer page,
        Integer size,
        Long totalElements,
        Long totalPages
) {
    /** True iff all envelope fields and the content list itself are non-null. */
    public boolean complete() {
        return cancellationId != null
                && eventId != null
                && content != null
                && page != null
                && size != null
                && totalElements != null
                && totalPages != null;
    }

    /**
     * Verifies envelope coherence against the pagination parameters used to request this page.
     * Does not validate individual entries: callers must check each {@link CancellationRecipientResponse}
     * independently.
     */
    public boolean consistentWith(UUID requestedEventId, UUID requestedCancellationId,
                                   int requestedPage, int requestedSize) {
        if (!complete()) {
            return false;
        }
        if (!requestedEventId.equals(eventId) || !requestedCancellationId.equals(cancellationId)) {
            return false;
        }
        if (page != requestedPage || size != requestedSize) {
            return false;
        }
        if (totalElements < 0 || content.size() > size) {
            return false;
        }
        // totalPages formula: ceil(totalElements / size), with 0 for empty list
        long expectedTotalPages = totalElements == 0 ? 0 : (totalElements + size - 1) / size;
        if (totalPages != expectedTotalPages) {
            return false;
        }
        if (totalElements == 0) {
            return content.isEmpty() && page == 0;
        }
        return !content.isEmpty() && page < totalPages;
    }
}
