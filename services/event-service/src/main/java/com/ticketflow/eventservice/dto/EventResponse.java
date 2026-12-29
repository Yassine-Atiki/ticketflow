package com.ticketflow.eventservice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventResponse(
        UUID id, String title, String description, CategoryResponse category,
        VenueResponse venue, Instant startDate, Instant endDate, String status,
        String imageUrl, List<TicketTierResponse> tiers,
        String organizerDisplayName, String attendanceInstructions, Instant archivedAt
) {
    public EventResponse(UUID id, String title, String description, CategoryResponse category, VenueResponse venue, Instant startDate, Instant endDate, String status, String imageUrl, List<TicketTierResponse> tiers) { this(id, title, description, category, venue, startDate, endDate, status, imageUrl, tiers, null, null, null); }

    public record CategoryResponse(Long id, String name, String description) {
    }

    public record VenueResponse(Long id, String name, String address, String city, Integer capacity) {
    }

    public record TicketTierResponse(
            UUID id, String name, BigDecimal price, String currency, int totalCapacity, int availableCapacity
    ) {
    }
}
