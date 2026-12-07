package com.ticketflow.eventservice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record EventSummaryResponse(
        UUID id,
        String title,
        String city,
        Instant startDate,
        BigDecimal minPrice,
        String status,
        EventResponse.CategoryResponse category,
        String availability
) {
}