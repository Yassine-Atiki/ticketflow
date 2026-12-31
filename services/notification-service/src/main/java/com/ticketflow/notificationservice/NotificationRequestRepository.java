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

    var confirmedAt = event.occurredAt() == null
            ? null
            : java.sql.Timestamp.from(event.occurredAt());

    String reminderStatus = confirmedAt == null
            ? "NO_TIMESTAMP"
            : "PENDING";

    return jdbc.update("""
            INSERT INTO notification_request (
                event_id,
                booking_id,
                customer_id,
                channel,
                status,
                booking_confirmed_at,
                reminder_plan_status,
                reminder_plan_next_attempt_at
            )
            VALUES (?, ?, ?, 'EMAIL', 'PENDING', ?, ?, ?)
            ON CONFLICT DO NOTHING
            """,
            event.eventId(),
            event.payload().bookingId(),
            event.payload().customerId(),
            confirmedAt,
            reminderStatus,
            confirmedAt
    ) == 1;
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
List<UUID> dueReminderPlans(Instant now, int limit) {

    return jdbc.query("""
            SELECT event_id
            FROM notification_request
            WHERE channel = 'EMAIL'
              AND reminder_plan_status = 'PENDING'
              AND reminder_plan_next_attempt_at <= ?
            ORDER BY reminder_plan_next_attempt_at, event_id
            LIMIT ?
            """,
            (row, index) -> row.getObject("event_id", UUID.class),
            java.sql.Timestamp.from(now),
            limit
    );
}

Optional<ReminderPlan> lockReminderPlan(UUID eventId, Instant now) {

    return jdbc.query("""
            SELECT booking_id,
                   customer_id,
                   booking_confirmed_at,
                   reminder_plan_attempt_count
            FROM notification_request
            WHERE event_id = ?
              AND channel = 'EMAIL'
              AND reminder_plan_status = 'PENDING'
              AND reminder_plan_next_attempt_at <= ?
              AND booking_confirmed_at IS NOT NULL
            FOR UPDATE
            """,
            (row, index) -> new ReminderPlan(
                    row.getObject("booking_id", UUID.class),
                    row.getObject("customer_id", UUID.class),
                    row.getTimestamp("booking_confirmed_at").toInstant(),
                    row.getInt("reminder_plan_attempt_count")
            ),
            eventId,
            java.sql.Timestamp.from(now)
    ).stream().findFirst();
}

void finishReminderPlan(
        UUID eventId,
        ReminderPlanStatus status,
        int attempts,
        Instant nextAttempt
) {

    jdbc.update("""
            UPDATE notification_request
            SET reminder_plan_status = ?,
                reminder_plan_attempt_count = ?,
                reminder_plan_next_attempt_at = ?
            WHERE event_id = ?
              AND channel = 'EMAIL'
              AND reminder_plan_status = 'PENDING'
            """,
            status.name(),
            attempts,
            nextAttempt == null
                    ? null
                    : java.sql.Timestamp.from(nextAttempt),
            eventId
    );
}

record ReminderPlan(
        UUID bookingId,
        UUID customerId,
        Instant confirmedAt,
        int attempts
) {}

enum ReminderPlanStatus {
    PENDING,
    PLANNED,
    SKIPPED,
    FAILED
}

    record PendingRequest(UUID bookingId, UUID customerId, int attemptCount, Instant firstDeliveryStartedAt) {}

    enum DeliveryStatus {
        SENT, SKIPPED
    }
}
