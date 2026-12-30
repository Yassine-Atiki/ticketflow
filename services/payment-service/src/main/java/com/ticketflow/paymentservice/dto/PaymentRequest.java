package com.ticketflow.paymentservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

public record PaymentRequest(
        @NotNull UUID bookingId,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,40}") String provider) {
}
