
package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.persistence.EventCancellationRepository;
import com.ticketflow.bookingservice.persistence.EventBookingGuard;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class EventCancellationService {

    private final BookingRepository bookings;
    private final EventCancellationRepository cancellations;
    private final JdbcTemplate jdbc;
    private final EventBookingGuard guard;

    public EventCancellationService(
            BookingRepository bookings,
            EventCancellationRepository cancellations,
            JdbcTemplate jdbc,
            EventBookingGuard guard
    ) {
        this.bookings = bookings;
        this.cancellations = cancellations;
        this.jdbc = jdbc;
        this.guard = guard;
    }

    @Transactional
    public boolean register(
            UUID cancellationId,
            UUID eventId,
            String correlationId,
            Instant requestedAt
    ) {
        guard.lock(eventId);

        return cancellations.register(
                cancellationId,
                eventId,
                correlationId,
                requestedAt
        );
    }

    @Transactional
    public int preparePendingAttempts(
            UUID cancellationId,
            UUID eventId
    ) {
        guard.lock(eventId);

        var states = jdbc.query("""
                SELECT status
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                  AND event_id = ?
                FOR UPDATE
                """,
                (row, index) -> row.getString("status"),
                cancellationId, eventId
        );

        if (states.isEmpty()) {
            throw new IllegalStateException(
                    "Unknown event cancellation"
            );
        }

        if (!"PENDING".equals(states.getFirst())) {
            return 0;
        }

        return jdbc.update("""
                UPDATE booking_attempt a
                SET release_event_id = hold_event_id
                WHERE a.hold_event_id = ?
                  AND a.release_event_id IS NULL
                  AND a.released_at IS NULL
                  AND NOT EXISTS (
                      SELECT 1
                      FROM booking b
                      WHERE b.id = a.booking_id
                  )
                """, eventId);
    }

    @Transactional
    public boolean isReadyToComplete(
            UUID cancellationId,
            UUID eventId
    ) {
        guard.lock(eventId);

        var states = jdbc.query("""
                SELECT status
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                  AND event_id = ?
                FOR UPDATE
                """,
                (row, index) -> row.getString("status"),
                cancellationId, eventId
        );

        if (states.isEmpty()
                || !"PENDING".equals(states.getFirst())) {
            return false;
        }

        Boolean pending = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM booking
                    WHERE event_id = ?
                      AND status IN (
                          'PENDING_PAYMENT',
                          'CONFIRMED'
                      )

                    UNION ALL

                    SELECT 1
                    FROM booking_attempt a
                    WHERE COALESCE(a.release_event_id, a.hold_event_id) = ?
                      AND a.released_at IS NULL
                      AND NOT EXISTS (
                          SELECT 1
                          FROM booking b
                          WHERE b.id = a.booking_id
                      )

                    UNION ALL

                    SELECT 1
                    FROM booking_capacity_release
                    WHERE event_id = ?
                      AND released_at IS NULL
                )
                """,
                Boolean.class,
                eventId, eventId, eventId
        );

        return Boolean.FALSE.equals(pending);
    }

    @Transactional
    public boolean completeCancellation(
            UUID cancellationId,
            UUID eventId,
            Instant completedAt
    ) {
        guard.lock(eventId);

        if (!isReadyToComplete(cancellationId, eventId)) {
            return false;
        }

        int updated = jdbc.update("""
                UPDATE booking_event_cancellation
                SET status = 'COMPLETED',
                    completed_at = ?
                WHERE cancellation_id = ?
                  AND event_id = ?
                  AND status = 'PENDING'
                """,
                completedAt.atOffset(ZoneOffset.UTC),
                cancellationId,
                eventId
        );

        if (updated != 1) {
            return false;
        }

        UUID messageId = UUID.randomUUID();

        int inserted = jdbc.update("""
                INSERT INTO booking_event_cancellation_outbox (
                    event_id,
                    cancellation_id,
                    aggregate_id,
                    event_type,
                    correlation_id,
                    payload,
                    created_at
                )
                SELECT ?,
                       cancellation_id,
                       event_id,
                       'BookingEventCancellationCompleted',
                       correlation_id,
                       jsonb_build_object(
                           'eventId', CAST(? AS text),
                           'eventType',
                               'BookingEventCancellationCompleted',
                           'schemaVersion', 1,
                           'occurredAt', CAST(? AS text),
                           'aggregateId', CAST(event_id AS text),
                           'correlationId', correlation_id,
                           'payload', jsonb_build_object(
                               'cancellationId',
                                   CAST(cancellation_id AS text),
                               'eventId',
                                   CAST(event_id AS text)
                           )
                       ),
                       ?
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                  AND event_id = ?
                """,
                messageId,
                messageId,
                completedAt.toString(),
                completedAt.atOffset(ZoneOffset.UTC),
                cancellationId,
                eventId
        );

        if (inserted != 1) {
            throw new IllegalStateException(
                    "Cancellation completion outbox failed"
            );
        }

        return true;
    }

    @Transactional
    public boolean cancelBooking(
            UUID cancellationId,
            UUID eventId,
            UUID bookingId,
            Instant cancelledAt
    ) {

        guard.lock(eventId);

        var states = jdbc.query("""
                SELECT status
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                  AND event_id = ?
                FOR UPDATE
                """,
                (row, index) -> row.getString("status"),
                cancellationId, eventId
        );

        if (states.isEmpty()) {
            throw new IllegalStateException(
                    "Unknown event cancellation"
            );
        }

        if (!"PENDING".equals(states.getFirst())) {
            return false;
        }

        var booking = bookings.findByIdForUpdate(bookingId)
                .orElseThrow();

        if (!eventId.equals(booking.getEventId())) {
            throw new IllegalArgumentException(
                    "Booking event mismatch"
            );
        }

        String status = booking.getStatus();

        if (!"PENDING_PAYMENT".equals(status)
                && !"CONFIRMED".equals(status)) {
            return false;
        }

        if ("CONFIRMED".equals(status)) {

            String paymentReference =
                    booking.getPaymentReference();

            if (paymentReference == null
                    || paymentReference.isBlank()) {
                throw new IllegalStateException(
                        "Confirmed booking has no payment reference"
                );
            }

            cancellations.retainConfirmedRecipient(
                    cancellationId,
                    bookingId
            );

            jdbc.update("""
                    INSERT INTO booking_event_cancellation_refund (
                        cancellation_id,
                        booking_id,
                        payment_reference,
                        request_id,
                        created_at
                    )
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (
                        cancellation_id,
                        booking_id,
                        payment_reference
                    ) DO NOTHING
                    """,
                    cancellationId,
                    bookingId,
                    paymentReference,
                    UUID.randomUUID(),
                    cancelledAt.atOffset(ZoneOffset.UTC)
            );
        }

        int updated = bookings.cancelForEvent(
                bookingId,
                eventId,
                "EVENT_CANCELLED",
                cancelledAt
        );

        if (updated != 1) {
            throw new IllegalStateException(
                    "Booking cancellation failed"
            );
        }

        jdbc.update("""
                INSERT INTO booking_capacity_release (
                    booking_id,
                    event_id,
                    requested_at
                )
                VALUES (?, ?, ?)
                ON CONFLICT (booking_id) DO NOTHING
                """,
                bookingId,
                eventId,
                cancelledAt.atOffset(ZoneOffset.UTC)
        );

        jdbc.update("""
                INSERT INTO booking_event_cancellation_pending_payment (
                    cancellation_id,
                    booking_id,
                    request_id,
                    created_at
                )
                SELECT ?, b.id, ?, ?
                FROM booking b
                WHERE b.id = ?
                  AND b.payment_reference IS NULL
                ON CONFLICT (cancellation_id, booking_id)
                DO NOTHING
                """,
                cancellationId,
                UUID.randomUUID(),
                cancelledAt.atOffset(ZoneOffset.UTC),
                bookingId
        );

        UUID messageId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO booking_outbox (
                    event_id, booking_id, event_type,
                    correlation_id, payload, created_at
                )
                SELECT ?, b.id, 'BookingCancelled',
                       c.correlation_id,
                       jsonb_build_object(
                           'eventId', CAST(? AS UUID),
                           'eventType', 'BookingCancelled',
                           'schemaVersion', 1,
                           'occurredAt', CAST(? AS TEXT),
                           'aggregateId', b.id,
                           'correlationId', c.correlation_id,
                           'payload', jsonb_build_object(
                               'bookingId', b.id,
                               'customerId', b.customer_id,
                               'eventId', b.event_id,
                               'status', b.status,
                               'cancellationId', c.cancellation_id,
                               'reason', 'EVENT_CANCELLED'
                           )
                       ),
                       ?
                FROM booking b
                JOIN booking_event_cancellation c
                  ON c.event_id = b.event_id
                WHERE b.id = ?
                  AND c.cancellation_id = ?
                """,
                messageId,
                messageId,
                cancelledAt.toString(),
                cancelledAt.atOffset(ZoneOffset.UTC),
                bookingId,
                cancellationId
        );

        return true;
    }
}
