package com.ticketflow.bookingservice.persistence;

import com.ticketflow.bookingservice.service.BookingPricing;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class BookingTest {

    @Test
    void construitUneReservationEnAttenteAvecSesPrixFiges() {
        var bookingId = UUID.randomUUID();
        var ticketTierId = UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var createdAt = Instant.parse("2026-12-05T20:00:00Z");
        var expiresAt = createdAt.plus(15, ChronoUnit.MINUTES);

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(ticketTierId, 2, unitPrice)),
                new BigDecimal("300.00"),
                "MAD"
        );

        var booking = new Booking(
                bookingId, UUID.randomUUID(), UUID.randomUUID(),
                "demande-001", quote, createdAt, expiresAt
        );

        assertEquals(bookingId, booking.getId());
        assertEquals("PENDING_PAYMENT", booking.getStatus());
        assertEquals(expiresAt, booking.getExpiresAt());
        assertEquals(new BigDecimal("300.00"), booking.getTotalAmount());
        assertEquals("MAD", booking.getCurrency());
        assertEquals(1, booking.getLines().size());

        var line = booking.getLines().getFirst();
        assertSame(booking, line.getBooking());
        assertEquals(ticketTierId, line.getTicketTierId());
        assertEquals(2, line.getQuantity());
        assertEquals(unitPrice, line.getUnitPriceSnapshot());
    }
}