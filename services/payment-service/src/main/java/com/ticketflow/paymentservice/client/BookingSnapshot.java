package com.ticketflow.paymentservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BookingSnapshot(
        UUID id,
        UUID customerId,
        String status,
        BigDecimal totalAmount,
        String currency,
        Instant expiresAt) {
}
