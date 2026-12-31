package com.ticketflow.eventservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public record UpdateEventDraftRequest(
        @NotBlank @Size(max = 255) String title,
        String description,
        String imageUrl,
        @NotNull @Positive Long categoryId,
        @NotNull @Positive Long venueId,
        @NotNull Instant startDate,
        @NotNull Instant endDate,
        @Size(max = 255) String organizerDisplayName,
        String attendanceInstructions
) {
    public UpdateEventDraftRequest(String title, String description, String imageUrl, Long categoryId, Long venueId, Instant startDate, Instant endDate) { this(title, description, imageUrl, categoryId, venueId, startDate, endDate, null, null); }
}