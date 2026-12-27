package com.ticketflow.notificationservice.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record EventNotificationSnapshotResponse(
        UUID eventId,
        String status,
        Instant startDate,
        Instant endDate,
        Long venueId,
        String venueName,
        Long eventVersion,
        Long scheduleVersion
) {

    private static final Set<String> VALIDATED_STATUSES =
            Set.of(
                    "DRAFT",
                    "PUBLISHED",
                    "CLOSED",
                    "CANCELLATION_PENDING",
                    "CANCELLED"
            );

    public EventNotificationSnapshotResponse(
            UUID eventId,
            String status,
            Instant startDate,
            Instant endDate,
            Long venueId,
            String venueName
    ) {
        this(
                eventId,
                status,
                startDate,
                endDate,
                venueId,
                venueName,
                null,
                null
        );
    }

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
        return status != null
                && VALIDATED_STATUSES.contains(status);
    }

    public boolean datesConsistent() {
        return startDate != null
                && endDate != null
                && endDate.isAfter(startDate);
    }

    public boolean hasValidVersion() {
        return eventVersion != null
                && eventVersion >= 0;
    }

    public EventNotificationSnapshotResponse(
            UUID eventId,
            String status,
            Instant startDate,
            Instant endDate,
            Long venueId,
            String venueName,
            Long eventVersion
    ) {
        this(
                eventId, status, startDate, endDate,
                venueId, venueName, eventVersion, null
        );
    }

    public boolean hasValidScheduleVersion() {
        return scheduleVersion != null
                && scheduleVersion >= 0;
    }

}