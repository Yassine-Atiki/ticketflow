
package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.persistence.EventBookingGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class BookingConfirmationService {

    private final BookingRepository bookings;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EventBookingGuard guard;

    public BookingConfirmationService(
            BookingRepository bookings,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            EventBookingGuard guard
    ) {
        this.bookings = bookings;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.guard = guard;
    }

    @Transactional
    public boolean confirm(
            UUID bookingId,
            String paymentReference,
            Instant confirmedAt
    ) {
        return processPayment(
                bookingId, paymentReference, confirmedAt, null
        ) == PaymentResult.CONFIRMED;
    }

    static boolean isValidCorrelationId(String correlationId) {
        return correlationId != null
                && correlationId.matches(
                    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{12}"
                );
    }

    public enum PaymentResult {
        CONFIRMED,
        DUPLICATE,
        REVIEW_REQUIRED
    }

    @Transactional
    public PaymentResult processPayment(
            UUID bookingId,
            String paymentReference,
            Instant confirmedAt
    ) {
        return processPayment(
                bookingId, paymentReference, confirmedAt, null
        );
    }

    @Transactional
    public PaymentResult processPayment(
            UUID bookingId,
            String paymentReference,
            Instant confirmedAt,
            String correlationId
    ) {

        if (paymentReference == null
                || paymentReference.isBlank()
                || paymentReference.length() > 100) {
            throw new IllegalArgumentException(
                    "Référence de paiement invalide."
            );
        }

        if (correlationId != null
                && !isValidCorrelationId(correlationId)) {
            throw new IllegalArgumentException(
                    "CorrelationId must be a valid UUID."
            );
        }

        var eventIdForGuard = jdbc.queryForObject("""
                SELECT event_id FROM booking WHERE id = ?
                """, UUID.class, bookingId);



        guard.lock(eventIdForGuard);

        // Une reference de paiement appartient a une seule reservation,
        // meme lorsque plusieurs evenements sont traites simultanement.
        jdbc.update("""
                INSERT INTO booking_payment_owner (
                    payment_reference,
                    booking_id
                )
                VALUES (?, ?)
                ON CONFLICT (payment_reference) DO NOTHING
                """,
                paymentReference,
                bookingId
        );

        UUID paymentOwner = jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_payment_owner
                WHERE payment_reference = ?
                """,
                UUID.class,
                paymentReference
        );

        if (!bookingId.equals(paymentOwner)) {
            jdbc.update("""
                    INSERT INTO booking_payment_review (
                        booking_id,
                        payment_reference,
                        reason,
                        received_at
                    )
                    VALUES (?, ?, 'PAYMENT_ALREADY_ASSIGNED', ?)
                    ON CONFLICT (
                        booking_id, payment_reference
                    ) DO NOTHING
                    """,
                    bookingId,
                    paymentReference,
                    confirmedAt.atOffset(ZoneOffset.UTC)
            );

            return PaymentResult.REVIEW_REQUIRED;
        }

        boolean cancellationRequested =
                guard.isCancellationRequested(eventIdForGuard);

        if (cancellationRequested ||
                bookings.confirmIfPendingAndNotExpired(
                    bookingId, paymentReference, confirmedAt
                ) == 0) {

            var existing = bookings.findById(bookingId)
                    .orElseThrow();

            // Gestion des paiements tardifs après annulation.
            if (cancellationRequested) {

                jdbc.update("""
                        INSERT INTO booking_event_cancellation_refund (
                            cancellation_id,
                            booking_id,
                            payment_reference,
                            request_id,
                            created_at
                        )
                        SELECT cancellation_id, ?, ?, ?, ?
                        FROM booking_event_cancellation
                        WHERE event_id = ?
                        ON CONFLICT (
                            cancellation_id,
                            booking_id,
                            payment_reference
                        ) DO NOTHING
                        """,
                        bookingId,
                        paymentReference,
                        UUID.randomUUID(),
                        confirmedAt.atOffset(ZoneOffset.UTC),
                        existing.getEventId()
                );
            }

            // Protection contre les paiements en double.
            if (paymentReference.equals(
                    existing.getPaymentReference()
            )) {
                return PaymentResult.DUPLICATE;
            }

            String reason =
                    !cancellationRequested
                    && "CONFIRMED".equals(existing.getStatus())
                    ? "DIFFERENT_PAYMENT"
                    : "LATE_PAYMENT";

            jdbc.update("""
                    INSERT INTO booking_payment_review (
                        booking_id,
                        payment_reference,
                        reason,
                        received_at
                    )
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (
                        booking_id, payment_reference
                    ) DO NOTHING
                    """,
                    bookingId,
                    paymentReference,
                    reason,
                    confirmedAt.atOffset(ZoneOffset.UTC)
            );

            // Ordinary late payments are compensated independently
            // of the collective event-cancellation feature flag.
            if (!cancellationRequested
                    && "LATE_PAYMENT".equals(reason)) {

                enqueueLatePaymentRefund(
                        bookingId,
                        paymentReference,
                        correlationId,
                        confirmedAt
                );
            }

            return PaymentResult.REVIEW_REQUIRED;
        }

        // Confirmation normale de la réservation.
        var booking = bookings.findById(bookingId)
                .orElseThrow();

        var eventId = UUID.randomUUID();

        var lines = booking.getLines().stream()
                .map(line -> Map.of(
                        "bookingLineId", line.getId(),
                        "ticketTierId", line.getTicketTierId(),
                        "quantity", line.getQuantity()
                ))
                .toList();

        var payload = Map.of(
                "bookingId", bookingId,
                "customerId", booking.getCustomerId(),
                "eventId", booking.getEventId(),
                "totalAmount", booking.getTotalAmount(),
                "currency", booking.getCurrency(),
                "lines", lines
        );

        var message = new HashMap<String, Object>();

        message.put("eventId", eventId);
        message.put("eventType", "BookingConfirmed");
        message.put("schemaVersion", 1);
        message.put("occurredAt", confirmedAt.toString());
        message.put("aggregateId", bookingId);

        // Only locally initiated confirmations may lack an incoming correlation ID.
        // Kafka payment events must provide a valid UUID.
        String effectiveCorrelationId = correlationId != null
                ? correlationId
                : UUID.randomUUID().toString();

        message.put("correlationId", effectiveCorrelationId);

        message.put("payload", payload);

        jdbc.update("""
                INSERT INTO booking_outbox (
                    event_id,
                    booking_id,
                    event_type,
                    correlation_id,
                    payload,
                    created_at
                )
                VALUES (
                    ?, ?, 'BookingConfirmed',
                    ?, CAST(? AS jsonb), ?
                )
                """,
                eventId,
                bookingId,
                effectiveCorrelationId,
                objectMapper.writeValueAsString(message),
                confirmedAt.atOffset(ZoneOffset.UTC)
        );

        return PaymentResult.CONFIRMED;
    }

    private void enqueueLatePaymentRefund(
            UUID bookingId,
            String paymentReference,
            String correlationId,
            Instant receivedAt
    ) {
        UUID paymentId;

        try {
            paymentId = UUID.fromString(paymentReference);

            if (!paymentId.toString().equalsIgnoreCase(paymentReference)) {
                return;
            }
        } catch (IllegalArgumentException exception) {
            // Legacy non-UUID references remain subject to manual review.
            return;
        }

        String effectiveCorrelationId = correlationId != null
                ? correlationId
                : UUID.randomUUID().toString();

        jdbc.update("""
                INSERT INTO booking_late_payment_refund (
                    request_id,
                    booking_id,
                    payment_id,
                    correlation_id,
                    created_at
                )
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (payment_id) DO NOTHING
                """,
                UUID.randomUUID(),
                bookingId,
                paymentId,
                effectiveCorrelationId,
                receivedAt.atOffset(ZoneOffset.UTC)
        );
    }
}
