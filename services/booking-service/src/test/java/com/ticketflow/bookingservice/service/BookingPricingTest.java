package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookingPricingTest {

    private final BookingPricing pricing = new BookingPricing();
    private final UUID standard = UUID.randomUUID();
    private final UUID vip = UUID.randomUUID();

    private final CreateBookingRequest request = new CreateBookingRequest(
            UUID.randomUUID(),
            List.of(
                    new CreateBookingRequest.Line(standard, 2),
                    new CreateBookingRequest.Line(vip, 1)
            )
    );

    @Test
    void calculeLeTotalEtConserveLesPrixUnitaires() {
        var quote = pricing.calculate(request, Map.of(
                standard, new BookingPricing.TierPrice(new BigDecimal("150.00"), "MAD"),
                vip, new BookingPricing.TierPrice(new BigDecimal("250.00"), "MAD")
        ));

        assertEquals(new BigDecimal("550.00"), quote.totalAmount());
        assertEquals("MAD", quote.currency());
        assertEquals(List.of(
                new BookingPricing.PricedLine(standard, 2, new BigDecimal("150.00")),
                new BookingPricing.PricedLine(vip, 1, new BigDecimal("250.00"))
        ), quote.lines());
    }

    @Test
    void refuseUneCategorieAbsenteDesTarifsDeLEvenement() {
        var erreur = assertThrows(BookingCreationRules.Violation.class,
                () -> pricing.calculate(request, Map.of(
                        standard, new BookingPricing.TierPrice(new BigDecimal("150.00"), "MAD")
                )));

        assertEquals("EVENT_NOT_BOOKABLE", erreur.code());
    }

    @Test
    void refuseDesDevisesDifferentes() {
        var erreur = assertThrows(BookingCreationRules.Violation.class,
                () -> pricing.calculate(request, Map.of(
                        standard, new BookingPricing.TierPrice(new BigDecimal("150.00"), "MAD"),
                        vip, new BookingPricing.TierPrice(new BigDecimal("25.00"), "EUR")
                )));

        assertEquals("EVENT_NOT_BOOKABLE", erreur.code());
    }
}