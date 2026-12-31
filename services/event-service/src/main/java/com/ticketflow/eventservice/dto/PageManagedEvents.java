package com.ticketflow.eventservice.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PageManagedEvents(
        List<Item> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public record Item(
            UUID id,
            String title,
            String status,
            Instant startDate,
            Instant endDate
    ) {}
}