package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.service.BookingConfirmedValidator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookingConfirmedContractTests {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final BookingConfirmedValidator validator = new BookingConfirmedValidator();

    @Test
    void bookingDocumentedPayloadIsAcceptedWithStableLineId() throws Exception {
        try (var input = getClass().getResourceAsStream("/booking-confirmed.json")) {
            assertNotNull(input);
            var event = mapper.readValue(new String(input.readAllBytes(), StandardCharsets.UTF_8),
                    BookingConfirmedEvent.class);
            validator.validate(event);
            assertEquals("payment-order-137", event.correlationId());
            assertEquals(UUID.fromString("3f9d7e26-493b-4d05-8506-63e22ec4623a"),
                    event.payload().lines().getFirst().bookingLineId());
            assertEquals(2, event.payload().lines().getFirst().quantity());
        }
    }

    @Test
    void missingBookingLineIdIsRejected() throws Exception {
        try (var input = getClass().getResourceAsStream("/booking-confirmed.json")) {
            assertNotNull(input);
            var json = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\"bookingLineId\": \"3f9d7e26-493b-4d05-8506-63e22ec4623a\",", "");
            assertEquals("Ligne de réservation invalide", assertThrows(IllegalArgumentException.class,
                    () -> validator.validate(mapper.readValue(json, BookingConfirmedEvent.class))).getMessage());
        }
    }
}
