package com.ticketflow.bookingservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@FeignClient(name = "event-service", contextId = "eventCatalogClient")
public interface EventCatalogClient {

    @GetMapping("/api/v1/events/{id}")
    EventDetails getEvent(@PathVariable("id") UUID id);

    record EventDetails(String status, List<TicketTier> tiers) {}

    record TicketTier(UUID id, BigDecimal price, String currency) {}
}