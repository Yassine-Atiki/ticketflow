package com.ticketflow.bookingservice.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class EventCancellationRepository {

    private final JdbcTemplate jdbc;

    public EventCancellationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public boolean register(
            UUID cancellationId,
            UUID eventId,
            String correlationId,
            Instant createdAt
    ) {
        Objects.requireNonNull(cancellationId);
        Objects.requireNonNull(eventId);
        Objects.requireNonNull(createdAt);

        if (correlationId == null
                || correlationId.isBlank()
                || correlationId.length() > 100) {
            throw new IllegalArgumentException("Invalid correlationId");
        }

        boolean inserted = jdbc.update("""
                INSERT INTO booking_event_cancellation (
                    cancellation_id, event_id,
                    correlation_id, created_at
                )
                VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                cancellationId,
                eventId,
                correlationId,
                Timestamp.from(createdAt)
        ) == 1;

        var stored = jdbc.query("""
                SELECT event_id, correlation_id
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                FOR UPDATE
                """,
                (row, i) -> new CancellationIdentity(
                        row.getObject("event_id", UUID.class),
                        row.getString("correlation_id")
                ),
                cancellationId
        ).stream().findFirst().orElseThrow(
                () -> new IllegalStateException(
                        "Conflicting event cancellation"
                )
        );

        if (!eventId.equals(stored.eventId())
                || !correlationId.equals(stored.correlationId())) {
            throw new IllegalStateException(
                    "Cancellation identity mismatch"
            );
        }

        return inserted;
    }

    /**
     * Must be called inside the transaction that cancels the booking.
     * The cancellation and booking rows are locked before retention.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean retainConfirmedRecipient(
            UUID cancellationId,
            UUID bookingId
    ) {
        var cancellation = jdbc.query("""
                SELECT event_id, status
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                FOR UPDATE
                """,
                (row, i) -> new CancellationState(
                        row.getObject("event_id", UUID.class),
                        row.getString("status")
                ),
                cancellationId
        ).stream().findFirst().orElseThrow();

        if (!"PENDING".equals(cancellation.status())) {
            throw new IllegalStateException(
                    "Cancellation recipient list is closed"
            );
        }

        var customerId = jdbc.query("""
                SELECT customer_id
                FROM booking
                WHERE id = ?
                  AND event_id = ?
                  AND status = 'CONFIRMED'
                FOR UPDATE
                """,
                (row, i) -> row.getObject("customer_id", UUID.class),
                bookingId,
                cancellation.eventId()
        ).stream().findFirst();

        if (customerId.isEmpty()) {
            return false;
        }

        return jdbc.update("""
                INSERT INTO booking_event_cancellation_recipient (
                    cancellation_id, booking_id, customer_id
                )
                VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                cancellationId,
                bookingId,
                customerId.get()
        ) == 1;
    }

    public Optional<String> findStatus(
            UUID eventId,
            UUID cancellationId
    ) {
        return jdbc.query("""
                SELECT status
                FROM booking_event_cancellation
                WHERE event_id = ?
                  AND cancellation_id = ?
                """,
                (row, i) -> row.getString("status"),
                eventId,
                cancellationId
        ).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public RecipientsPage recipients(
            UUID eventId,
            UUID cancellationId,
            int page,
            int size
    ) {
        if (page < 0 || size < 1 || size > 50) {
            throw new IllegalArgumentException("Invalid pagination");
        }

        if (!findStatus(eventId, cancellationId)
                .filter("COMPLETED"::equals)
                .isPresent()) {
            throw new IllegalStateException(
                    "Cancellation is not completed"
            );
        }

        long total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_recipient
                WHERE cancellation_id = ?
                """, Long.class, cancellationId);

        List<Recipient> content = jdbc.query("""
                SELECT booking_id, customer_id
                FROM booking_event_cancellation_recipient
                WHERE cancellation_id = ?
                ORDER BY booking_id
                LIMIT ? OFFSET ?
                """,
                (row, i) -> new Recipient(
                        row.getObject("booking_id", UUID.class),
                        row.getObject("customer_id", UUID.class)
                ),
                cancellationId,
                size,
                (long) page * size
        );

        long totalPages = total / size
                + (total % size == 0 ? 0 : 1);

        return new RecipientsPage(
                cancellationId,
                eventId,
                content,
                page,
                size,
                total,
                totalPages
        );
    }

    private record CancellationIdentity(
            UUID eventId,
            String correlationId
    ) {}

    private record CancellationState(
            UUID eventId,
            String status
    ) {}

    public record Recipient(
            UUID bookingId,
            UUID customerId
    ) {}

    public record RecipientsPage(
            UUID cancellationId,
            UUID eventId,
            List<Recipient> content,
            int page,
            int size,
            long totalElements,
            long totalPages
    ) {}
}