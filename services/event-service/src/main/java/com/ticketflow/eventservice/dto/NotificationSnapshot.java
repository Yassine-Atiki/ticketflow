package com.ticketflow.eventservice.dto;

import java.time.Instant;
import java.util.UUID;

public record NotificationSnapshot(
        UUID eventId,
        String status,
        Instant startDate,
        Instant endDate,
        Long venueId,
        String venueName,
         long eventVersion,
        long scheduleVersion

) {
}