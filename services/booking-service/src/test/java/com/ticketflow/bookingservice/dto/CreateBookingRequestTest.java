package com.ticketflow.bookingservice.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreateBookingRequestTest {

    private static final ValidatorFactory FACTORY =
            Validation.buildDefaultValidatorFactory();

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void accepteUneDemandeValide() {
        var request = new CreateBookingRequest(
                EVENT_ID, List.of(new CreateBookingRequest.Line(TIER_ID, 2))
        );

        assertTrue(FACTORY.getValidator().validate(request).isEmpty());
    }

    @Test
    void refuseUneDemandeSansEvenement() {
        var request = new CreateBookingRequest(
                null, List.of(new CreateBookingRequest.Line(TIER_ID, 2))
        );

        verifierErreur(request, "eventId");
    }

    @Test
    void refuseUneListeVide() {
        verifierErreur(new CreateBookingRequest(EVENT_ID, List.of()), "lines");
    }

    @Test
    void refuseUneQuantiteNulleOuNegative() {
        for (int quantity : List.of(0, -1)) {
            var request = new CreateBookingRequest(
                    EVENT_ID, List.of(new CreateBookingRequest.Line(TIER_ID, quantity))
            );

            verifierErreur(request, "lines[0].quantity");
        }
    }

    private void verifierErreur(CreateBookingRequest request, String champ) {
        var erreurs = FACTORY.getValidator().validate(request);

        assertEquals(1, erreurs.size());
        assertEquals(champ, erreurs.iterator().next().getPropertyPath().toString());
    }
}