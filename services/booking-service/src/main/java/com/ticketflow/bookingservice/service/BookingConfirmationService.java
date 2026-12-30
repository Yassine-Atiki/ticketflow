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
        return processPayment(bookingId, paymentReference, confirmedAt) == PaymentResult.CONFIRMED;
    }

    public enum PaymentResult { CONFIRMED, DUPLICATE, REVIEW_REQUIRED }

    @Transactional
    public PaymentResult processPayment(UUID bookingId, String paymentReference, Instant confirmedAt) {
        if (paymentReference == null || paymentReference.isBlank()
                || paymentReference.length() > 100) {
            throw new IllegalArgumentException("Référence de paiement invalide.");
        }

        if (bookings.confirmIfPendingAndNotExpired(
                bookingId, paymentReference, confirmedAt
        ) == 0) {
            var existing = bookings.findById(bookingId).orElseThrow();
            if (paymentReference.equals(existing.getPaymentReference())) {
                return PaymentResult.DUPLICATE;
            }
            String reason = "CONFIRMED".equals(existing.getStatus())
                    ? "DIFFERENT_PAYMENT" : "LATE_PAYMENT";
            jdbc.update("""
                INSERT INTO booking_payment_review (booking_id, payment_reference, reason, received_at)
                VALUES (?, ?, ?, ?) ON CONFLICT (booking_id, payment_reference) DO NOTHING
                """, bookingId, paymentReference, reason, confirmedAt.atOffset(ZoneOffset.UTC));
            enqueueRefundRequested(bookingId, paymentReference, reason, confirmedAt);
            return PaymentResult.REVIEW_REQUIRED;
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

        return PaymentResult.CONFIRMED;
    }

    private void enqueueRefundRequested(
            UUID bookingId, String paymentReference, String reason, Instant occurredAt
    ) {
        UUID paymentId;
        try {
            paymentId = UUID.fromString(paymentReference);
        } catch (IllegalArgumentException exception) {
            return;
        }
        UUID requestId = UUID.randomUUID();
        var message = Map.of(
                "eventId", requestId,
                "eventType", "PaymentRefundRequested",
                "schemaVersion", 1,
                "occurredAt", occurredAt.toString(),
                "aggregateId", bookingId,
                "correlationId", paymentReference,
                "payload", Map.of(
                        "requestId", requestId,
                        "bookingId", bookingId,
                        "paymentId", paymentId,
                        "reason", reason
                )
        );
        jdbc.update("""
                INSERT INTO booking_outbox
                (event_id, booking_id, event_type, payload, created_at)
                VALUES (?, ?, 'PaymentRefundRequested', CAST(? AS jsonb), ?)
                ON CONFLICT (booking_id, event_type) DO NOTHING
                """, requestId, bookingId, objectMapper.writeValueAsString(message),
                occurredAt.atOffset(ZoneOffset.UTC));
    }
}
