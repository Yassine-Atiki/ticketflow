package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;

public record EventUpdatedEvent(
        UUID eventId,
        UUID aggregateId,
        String eventType,
        Instant occurredAt,
        String correlationId,
        int schemaVersion,
        Payload payload
) {

    public record Payload(
            Long eventVersion,
            Long scheduleVersion,
            Changes changes
    ) {}

    public record Changes(
            DateChange startDate,
            DateChange endDate,
            VenueChange venue
    ) {}

    public record DateChange(
            Instant oldValue,
            Instant newValue
    ) {}

    public record VenueChange(
            Venue oldValue,
            Venue newValue
    ) {}

    public record Venue(
            Long id,
            String name
    ) {}

    public void validate() {

        if (eventId == null
                || aggregateId == null
                || !"EventUpdated".equals(eventType)
                || occurredAt == null
                || correlationId == null
                || correlationId.isBlank()
                || schemaVersion != 1
                || payload == null
                || payload.eventVersion() == null
                || payload.eventVersion() < 0
                || payload.scheduleVersion() == null
                || payload.scheduleVersion() < 0
                || payload.changes() == null) {

            throw new IllegalArgumentException(
                    "Invalid EventUpdated message"
            );
        }

        var changes = payload.changes();

        if (changes.startDate() == null
                && changes.endDate() == null
                && changes.venue() == null) {

            throw new IllegalArgumentException(
                    "EventUpdated contains no changes"
            );
        }

        validateDate(changes.startDate());
        validateDate(changes.endDate());

        if (changes.venue() != null) {
            validateVenue(changes.venue().oldValue());
            validateVenue(changes.venue().newValue());
        }
    }

    private static void validateDate(DateChange change) {
        if (change != null
                && (change.oldValue() == null
                || change.newValue() == null
                || change.oldValue().equals(change.newValue()))) {

            throw new IllegalArgumentException(
                    "Invalid date change"
            );
        }
    }

    private static void validateVenue(Venue venue) {
        if (venue == null
                || venue.id() == null
                || venue.name() == null
                || venue.name().isBlank()) {

            throw new IllegalArgumentException(
                    "Invalid venue"
            );
        }
    }
}