package com.ticketflow.notificationservice.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Event snapshot received over the internal M2M contract validated with the Event team.
 * Event owns this data. Only the four validated statuses are expected; an unknown status,
 * a missing field or incoherent dates make the response invalid. This snapshot carries no
 * reminder-eligibility decision: which statuses allow reminders remains a business validation.
 */
public record EventNotificationSnapshotResponse(
        UUID eventId,
        String status,
        Instant startDate,
        Instant endDate,
        Long venueId,
        String venueName
) {
    private static final Set<String> VALIDATED_STATUSES =
            Set.of("DRAFT", "PUBLISHED", "CLOSED", "CANCELLATION_PENDING", "CANCELLED");

    public boolean complete() {
        return eventId != null
                && status != null
                && !status.isBlank()
                && startDate != null
                && endDate != null
                && venueId != null
                && venueName != null
                && !venueName.isBlank();
    }

    public boolean knownStatus() {
        return VALIDATED_STATUSES.contains(status);
    }

    public boolean datesConsistent() {
        return startDate != null && endDate != null && endDate.isAfter(startDate);
    }
}
