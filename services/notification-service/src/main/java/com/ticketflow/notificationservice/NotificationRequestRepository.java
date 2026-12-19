package com.ticketflow.notificationservice;

import java.util.Optional;
import java.util.UUID;
import java.util.List;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRequestRepository {

    private final JdbcTemplate jdbc;

    public NotificationRequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean enqueueConfirmation(BookingConfirmedEvent event) {
        return jdbc.update("""
                INSERT INTO notification_request (event_id, booking_id, customer_id, channel, status)
                VALUES (?, ?, ?, 'EMAIL', 'PENDING')
                ON CONFLICT DO NOTHING
                """, event.eventId(), event.payload().bookingId(), event.payload().customerId()) == 1;
    }

    Optional<PendingRequest> lockPendingEmail(UUID eventId, Instant now) {
        return jdbc.query("""
                SELECT booking_id, customer_id, attempt_count, first_delivery_started_at
                FROM notification_request
                WHERE event_id = ? AND channel = 'EMAIL' AND status = 'PENDING' AND next_attempt_at <= ?
                  AND first_delivery_started_at IS NOT NULL
                FOR UPDATE
                """, (row, index) -> new PendingRequest(
                row.getObject("booking_id", UUID.class),
                row.getObject("customer_id", UUID.class),
                row.getInt("attempt_count"),
                row.getTimestamp("first_delivery_started_at").toInstant()
        ), eventId, java.sql.Timestamp.from(now)).stream().findFirst();
    }

    void markDeliveryStarted(UUID eventId, Instant now) {
        jdbc.update("""
                UPDATE notification_request SET first_delivery_started_at = ?
                WHERE event_id = ? AND channel = 'EMAIL' AND status = 'PENDING'
                  AND next_attempt_at <= ? AND first_delivery_started_at IS NULL
                """, java.sql.Timestamp.from(now), eventId, java.sql.Timestamp.from(now));
    }

    void requireManualReview(UUID eventId) {
        jdbc.update("UPDATE notification_request SET status = 'REVIEW_REQUIRED' WHERE event_id = ?", eventId);
    }

    void finish(UUID eventId, DeliveryStatus status) {
        jdbc.update("UPDATE notification_request SET status = ?, attempt_count = attempt_count + 1 WHERE event_id = ?", status.name(), eventId);
    }

    List<UUID> dueEmails(Instant now, int limit) {
        return jdbc.query("""
                SELECT event_id FROM notification_request
                WHERE channel = 'EMAIL' AND status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY next_attempt_at, event_id LIMIT ?
                """, (row, index) -> row.getObject("event_id", UUID.class),
                java.sql.Timestamp.from(now), limit);
    }

    void recordFailure(UUID eventId, int attempts, Instant nextAttempt, boolean exhausted) {
        jdbc.update("""
                UPDATE notification_request SET attempt_count = ?, next_attempt_at = ?, status = ?
                WHERE event_id = ?
                """, attempts, java.sql.Timestamp.from(nextAttempt), exhausted ? "FAILED" : "PENDING", eventId);
    }

    record PendingRequest(UUID bookingId, UUID customerId, int attemptCount, Instant firstDeliveryStartedAt) {}

    enum DeliveryStatus {
        SENT, SKIPPED
    }
}
