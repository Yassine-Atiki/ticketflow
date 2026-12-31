package com.ticketflow.eventservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CreateEventRequest(
        @NotBlank @Size(max = 255) String title,
        String description,
        @NotNull @Positive Long categoryId,
        @NotNull @Positive Long venueId,
        @NotNull Instant startDate,
        @NotNull Instant endDate,
        String imageUrl,
        List<@NotNull @Valid TicketTierRequest> tiers,
        @Size(max = 255) String organizerDisplayName,
        String attendanceInstructions
) {
    public CreateEventRequest(String title, String description, Long categoryId, Long venueId, Instant startDate, Instant endDate, String imageUrl, List<TicketTierRequest> tiers) { this(title, description, categoryId, venueId, startDate, endDate, imageUrl, tiers, null, null); }

    public record TicketTierRequest(
            @NotBlank String name,
            @NotNull @PositiveOrZero BigDecimal price,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @NotNull @Positive Integer totalCapacity
    ) {
    }
}