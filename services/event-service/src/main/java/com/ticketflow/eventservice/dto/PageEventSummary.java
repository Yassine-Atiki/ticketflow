package com.ticketflow.eventservice.dto;

import java.util.List;

public record PageEventSummary(
        List<EventSummaryResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
}