package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class BookingCancellationService {

    private final BookingRepository bookings;
    private final JdbcTemplate jdbc;

    public BookingCancellationService(BookingRepository bookings, JdbcTemplate jdbc) {
        this.bookings = bookings;
        this.jdbc = jdbc;
    }

    @Transactional
    public boolean cancel(UUID bookingId, UUID customerId, String reason, Instant cancelledAt) {
        if (reason != null && reason.length() > 255) {
            throw new IllegalArgumentException("Le motif est limité à 255 caractères.");
        }

        if (bookings.cancelPendingBooking(bookingId, customerId, reason, cancelledAt) == 0) {
            return false;
        }

        jdbc.update("""
                INSERT INTO booking_capacity_release
                    (booking_id, event_id, requested_at)
                SELECT id, event_id, ?
                FROM booking
                WHERE id = ?
                """, cancelledAt.atOffset(ZoneOffset.UTC), bookingId);

        UUID messageId = UUID.randomUUID();

        jdbc.update("""
        INSERT INTO booking_outbox
            (event_id, booking_id, event_type, payload, created_at)
        SELECT ?, b.id, 'BookingCancelled',
               jsonb_build_object(
                   'eventId', CAST(? AS UUID),
                   'eventType', 'BookingCancelled',
                   'schemaVersion', 1,
                   'occurredAt', CAST(? AS TEXT),
                   'aggregateId', b.id,
                   'payload', jsonb_build_object(
                       'bookingId', b.id,
                       'customerId', b.customer_id,
                       'eventId', b.event_id,
                       'status', b.status
                   )
               ),
               b.updated_at
        FROM booking b
        WHERE b.id = ?
        """, messageId, messageId, cancelledAt.toString(), bookingId);

        return true;
    }

    @Transactional
    public boolean cancelConfirmedAfterRefund(UUID bookingId, String reason, Instant cancelledAt) {
        if (bookings.cancelConfirmedBooking(bookingId, reason, cancelledAt) == 0) {
            var existing = bookings.findById(bookingId);
            return existing.isPresent() && "CANCELLED".equals(existing.get().getStatus());
        }

        jdbc.update("""
                INSERT INTO booking_capacity_release
                    (booking_id, event_id, requested_at)
                SELECT id, event_id, ?
                FROM booking
                WHERE id = ?
                """, cancelledAt.atOffset(ZoneOffset.UTC), bookingId);

        UUID messageId = UUID.randomUUID();

        jdbc.update("""
        INSERT INTO booking_outbox
            (event_id, booking_id, event_type, payload, created_at)
        SELECT ?, b.id, 'BookingCancelled',
               jsonb_build_object(
                   'eventId', CAST(? AS UUID),
                   'eventType', 'BookingCancelled',
                   'schemaVersion', 1,
                   'occurredAt', CAST(? AS TEXT),
                   'aggregateId', b.id,
                   'payload', jsonb_build_object(
                       'bookingId', b.id,
                       'customerId', b.customer_id,
                       'eventId', b.event_id,
                       'status', b.status
                   )
               ),
               b.updated_at
        FROM booking b
        WHERE b.id = ?
        """, messageId, messageId, cancelledAt.toString(), bookingId);

        return true;
    }
}
