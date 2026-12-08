package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookingCreationRulesTest {

    private final BookingCreationRules rules = new BookingCreationRules(10);

    private final UUID eventId = UUID.randomUUID();
    private final UUID standardTier = UUID.randomUUID();
    private final UUID vipTier = UUID.randomUUID();

    @Test
    void accepteUnTotalEgalALaLimite() {
        var request = new CreateBookingRequest(eventId, List.of(
                new CreateBookingRequest.Line(standardTier, 6),
                new CreateBookingRequest.Line(vipTier, 4)
        ));

        assertDoesNotThrow(() -> rules.validate(request));
    }

    @Test
    void refuseUnTotalSuperieurALaLimite() {
        var request = new CreateBookingRequest(eventId, List.of(
                new CreateBookingRequest.Line(standardTier, 6),
                new CreateBookingRequest.Line(vipTier, 5)
        ));

        var erreur = assertThrows(
                BookingCreationRules.Violation.class, () -> rules.validate(request)
        );
        assertEquals("QUANTITY_LIMIT_EXCEEDED", erreur.code());
    }

    @Test
    void refuseDeuxLignesPourLaMemeCategorie() {
        var request = new CreateBookingRequest(eventId, List.of(
                new CreateBookingRequest.Line(standardTier, 2),
                new CreateBookingRequest.Line(standardTier, 3)
        ));

        var erreur = assertThrows(
                BookingCreationRules.Violation.class, () -> rules.validate(request)
        );
        assertEquals("VALIDATION_ERROR", erreur.code());
    }
}