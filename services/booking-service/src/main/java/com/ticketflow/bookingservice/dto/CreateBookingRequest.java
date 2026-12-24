package com.ticketflow.bookingservice.dto;

import jakarta.validation.Valid; //demande à Java de vérifier aussi les champs de chaque ligne.
import jakarta.validation.constraints.NotEmpty; //exige au moins une ligne
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive; //exige une quantité supérieure à zéro

import java.util.List;
import java.util.UUID;

public record CreateBookingRequest(
        @NotNull UUID eventId,
        @NotEmpty List<@NotNull @Valid Line> lines
) {
    public record Line(
            @NotNull UUID ticketTierId,
            @NotNull @Positive Integer quantity
    ) {
    }
}