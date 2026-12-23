package com.ticketflow.eventservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;
import java.util.UUID;

public record CapacityRequest(
        @NotNull UUID bookingId,
        @NotEmpty List<@NotNull @Valid CapacityLine> lines
) {
    public record CapacityLine(
            @NotNull UUID ticketTierId,
            @NotNull @Positive Integer quantity
    ) {
    }
}