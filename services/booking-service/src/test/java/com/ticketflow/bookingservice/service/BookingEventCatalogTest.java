package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.EventCatalogClient;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookingEventCatalogTest {

    @Test
    void recupereLesTarifsDUnEvenementPublie() {
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var price = new BigDecimal("150.00");

        EventCatalogClient client = requestedId -> {
            assertEquals(eventId, requestedId);
            return new EventCatalogClient.EventDetails(
                    "PUBLISHED",
                    List.of(new EventCatalogClient.TicketTier(tierId, price, "MAD"))
            );
        };

        var catalog = new BookingEventCatalog(client);

        assertEquals(
                new BookingPricing.TierPrice(price, "MAD"),
                catalog.getPrices(eventId).get(tierId)
        );
    }

    @Test
    void refuseUnEvenementFerme() {
        EventCatalogClient client = id ->
                new EventCatalogClient.EventDetails("CLOSED", List.of());

        var catalog = new BookingEventCatalog(client);

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> catalog.getPrices(UUID.randomUUID())
        );

        assertEquals("EVENT_NOT_BOOKABLE", error.code());
    }
}