package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Instant;

public record UpdateEventScheduleRequest(
        @NotNull Instant startDate,
        @NotNull Instant endDate,
        @NotNull @Positive Long venueId
) {
}