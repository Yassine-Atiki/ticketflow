package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

@Service
public class BookingConfirmationService {

    private final BookingRepository bookings;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public BookingConfirmationService(
            BookingRepository bookings, JdbcTemplate jdbc, ObjectMapper objectMapper
    ) {
        this.bookings = bookings;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public boolean confirm(UUID bookingId, String paymentReference, Instant confirmedAt) {
        if (paymentReference == null || paymentReference.isBlank()
                || paymentReference.length() > 100) {
            throw new IllegalArgumentException("Référence de paiement invalide.");
        }

        if (bookings.confirmIfPendingAndNotExpired(
                bookingId, paymentReference, confirmedAt
        ) == 0) {
            return false;
        }

        var booking = bookings.findById(bookingId).orElseThrow();
        var eventId = UUID.randomUUID();

        var lines = booking.getLines().stream()
                .map(line -> Map.of(
                        "bookingLineId", line.getId(),
                        "ticketTierId", line.getTicketTierId(),
                        "quantity", line.getQuantity()
                ))
                .toList();

        var message = Map.of(
                "eventId", eventId,
                "eventType", "BookingConfirmed",
                "schemaVersion", 1,
                "occurredAt", confirmedAt.toString(),
                "aggregateId", bookingId,
                "payload", Map.of(
                        "bookingId", bookingId,
                        "customerId", booking.getCustomerId(),
                        "eventId", booking.getEventId(),
                        "totalAmount", booking.getTotalAmount(),
                        "currency", booking.getCurrency(),
                        "lines", lines
                )
        );

        jdbc.update("""
                INSERT INTO booking_outbox
                (event_id, booking_id, event_type, payload, created_at)
                VALUES (?, ?, 'BookingConfirmed', CAST(? AS jsonb), ?)
                """, eventId, bookingId, objectMapper.writeValueAsString(message),
                confirmedAt.atOffset(ZoneOffset.UTC));

        return true;
    }
}
