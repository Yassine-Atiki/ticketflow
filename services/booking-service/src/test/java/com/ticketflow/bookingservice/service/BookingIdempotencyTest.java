package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BookingIdempotencyTest {
    @Test
    void compareLeContenuSansIgnorerLesDoublons() {
        var event = UUID.randomUUID();
        var a = new CreateBookingRequest.Line(UUID.randomUUID(), 1);
        var b = new CreateBookingRequest.Line(UUID.randomUUID(), 1);
        var original = new CreateBookingRequest(event, List.of(a, b));
        var reordered = new CreateBookingRequest(event, List.of(b, a));
        var duplicate = new CreateBookingRequest(event, List.of(a, a));
        assertEquals(BookingIdempotency.fingerprint(original), BookingIdempotency.fingerprint(reordered));
        assertNotEquals(BookingIdempotency.fingerprint(original), BookingIdempotency.fingerprint(duplicate));
        assertEquals("VALIDATION_ERROR", assertThrows(BookingCreationRules.Violation.class,
                () -> new BookingCreationRules(10).validate(duplicate)).code());
    }
}