package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.EventCatalogClient;
import feign.FeignException;

import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class BookingEventCatalog {

    private final EventCatalogClient client;

    public BookingEventCatalog(EventCatalogClient client) {
        this.client = client;
    }

    public Map<UUID, BookingPricing.TierPrice> getPrices(UUID eventId) {
        EventCatalogClient.EventDetails event;

        try {
            event = client.getEvent(eventId);
        } catch (FeignException.NotFound exception) {
            throw new BookingCreationRules.Violation(
                    "EVENT_NOT_FOUND", "L’événement demandé est introuvable."
            );
        } catch (FeignException exception) {
            throw new BookingCreationRules.Violation(
                    "DEPENDENCY_UNAVAILABLE", "Event Service est indisponible."
            );
        }

        if (!"PUBLISHED".equals(event.status())) {
            throw new BookingCreationRules.Violation(
                    "EVENT_NOT_BOOKABLE", "Cet événement n’est pas ouvert à la réservation."
            );
        }

        Map<UUID, BookingPricing.TierPrice> prices = new HashMap<>();

        for (var tier : event.tiers()) {
            prices.put(tier.id(), new BookingPricing.TierPrice(
                    tier.price(), tier.currency()
            ));
        }

        return Map.copyOf(prices);
    }
}