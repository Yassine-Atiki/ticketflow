package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.List;

@Service
public class BookingExpirationService {

    private final BookingRepository bookings;
    private final JdbcTemplate jdbc;
    private final BookingCapacity capacity;

    public BookingExpirationService(
            BookingRepository bookings, JdbcTemplate jdbc, BookingCapacity capacity
    ) {
        this.bookings = bookings;
        this.jdbc = jdbc;
        this.capacity = capacity;
    }

    public List<UUID> findPendingReleaseIds() {
        return jdbc.query("""
            SELECT booking_id
            FROM booking_capacity_release
            WHERE released_at IS NULL
            ORDER BY requested_at, booking_id
            """, (row, rowNumber) -> row.getObject("booking_id", UUID.class));
    }

    @Transactional
    public boolean expire(UUID bookingId, Instant cutoff) {
        if (bookings.expireIfDue(bookingId, cutoff) == 0) {
            return false;
        }

        // L'événement vient de la réservation enregistrée.
        jdbc.update("""
                INSERT INTO booking_capacity_release
                    (booking_id, event_id, requested_at)
                SELECT id, event_id, ?
                FROM booking
                WHERE id = ?
                """, cutoff.atOffset(ZoneOffset.UTC), bookingId);

        UUID messageId = UUID.randomUUID();

        jdbc.update("""
        INSERT INTO booking_outbox
            (event_id, booking_id, event_type, payload, created_at)
        SELECT ?, id, 'BookingExpired',
               jsonb_build_object(
                   'eventId', CAST(? AS UUID),
                   'eventType', 'BookingExpired',
                   'schemaVersion', 1,
                   'occurredAt', CAST(? AS TEXT),
                   'aggregateId', id,
                   'correlationId', CAST(id AS TEXT),
                   'payload', jsonb_build_object(
                       'bookingId', id,
                       'customerId', customer_id,
                       'eventId', event_id
                   )
               ),
               ?
        FROM booking
        WHERE id = ?
        """, messageId, messageId, cutoff.toString(),
                cutoff.atOffset(ZoneOffset.UTC), bookingId);

        return true;
    }

    @Transactional
    public boolean releaseExpiredBooking(UUID bookingId) {
        var pendingEvents = jdbc.query("""
            SELECT event_id
            FROM booking_capacity_release
            WHERE booking_id = ?
              AND released_at IS NULL
            FOR UPDATE
            """, (row, rowNumber) -> row.getObject("event_id", UUID.class),
                bookingId);

        if (pendingEvents.isEmpty()) {
            return false;
        }

        capacity.release(pendingEvents.getFirst(), bookingId);

        jdbc.update("""
            UPDATE booking_capacity_release
            SET released_at = CURRENT_TIMESTAMP
            WHERE booking_id = ?
            """, bookingId);

        return true;
    }
}
