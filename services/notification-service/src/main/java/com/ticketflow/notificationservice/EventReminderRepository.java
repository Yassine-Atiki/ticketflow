package com.ticketflow.notificationservice;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class EventReminderRepository {
    private final JdbcTemplate jdbc;

    public EventReminderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean schedule(EventReminderPlanner.Reminder reminder) {
        return jdbc.update("""
                INSERT INTO event_reminder (booking_id, customer_id, event_id, event_start, due_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, reminder.bookingId(), reminder.customerId(), reminder.eventId(),
                Timestamp.from(reminder.eventStart()), Timestamp.from(reminder.dueAt())) == 1;
    }
public boolean reschedule(
        EventReminderPlanner.Reminder original,
        EventReminderPlanner.Reminder revised
) {

    if (!original.bookingId().equals(revised.bookingId())
            || !original.customerId().equals(revised.customerId())
            || !original.eventId().equals(revised.eventId())) {

        throw new IllegalArgumentException(
                "Cannot change reminder identity"
        );
    }

    return jdbc.update("""
            UPDATE event_reminder
            SET event_start = ?,
                due_at = ?,
                next_attempt_at = NULL
            WHERE booking_id = ?
              AND customer_id = ?
              AND event_id = ?
              AND event_start = ?
              AND status = 'SCHEDULED'
              AND attempt_count = 0
              AND first_delivery_started_at IS NULL
            """,
            Timestamp.from(revised.eventStart()),
            Timestamp.from(revised.dueAt()),
            original.bookingId(),
            original.customerId(),
            original.eventId(),
            Timestamp.from(original.eventStart())
    ) == 1;
}

    public List<EventReminderPlanner.Reminder> findDue(Instant now, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid reminder batch size");
        return jdbc.query("""
                SELECT booking_id, customer_id, event_id, event_start, due_at
                FROM event_reminder
                WHERE status = 'SCHEDULED' AND COALESCE(next_attempt_at, due_at) <= ? AND event_start > ?
                ORDER BY due_at, booking_id, event_start LIMIT ?
                """, (row, i) -> new EventReminderPlanner.Reminder(
                row.getObject("booking_id", UUID.class), row.getObject("customer_id", UUID.class),
                row.getObject("event_id", UUID.class), row.getTimestamp("event_start").toInstant(),
                row.getTimestamp("due_at").toInstant()), Timestamp.from(now), Timestamp.from(now), limit);
    }

    public int expire(Instant now) {
        return jdbc.update("UPDATE event_reminder SET status = 'EXPIRED' WHERE status = 'SCHEDULED' AND event_start <= ?",
                Timestamp.from(now));
    }

    void markStarted(EventReminderPlanner.Reminder reminder, Instant now) {
        jdbc.update("""
                UPDATE event_reminder SET first_delivery_started_at = ?
                WHERE booking_id = ? AND event_start = ? AND status = 'SCHEDULED'
                  AND first_delivery_started_at IS NULL AND COALESCE(next_attempt_at, due_at) <= ? AND event_start > ?
                """, Timestamp.from(now), reminder.bookingId(), Timestamp.from(reminder.eventStart()), Timestamp.from(now), Timestamp.from(now));
    }

    java.util.Optional<Pending> lockDue(EventReminderPlanner.Reminder reminder, Instant now) {
        return jdbc.query("""
                SELECT attempt_count, first_delivery_started_at FROM event_reminder
                WHERE booking_id = ? AND event_start = ? AND status = 'SCHEDULED'
                  AND first_delivery_started_at IS NOT NULL AND COALESCE(next_attempt_at, due_at) <= ? AND event_start > ?
                FOR UPDATE
                """, (row, i) -> new Pending(row.getInt("attempt_count"), row.getTimestamp("first_delivery_started_at").toInstant()),
                reminder.bookingId(), Timestamp.from(reminder.eventStart()), Timestamp.from(now), Timestamp.from(now)).stream().findFirst();
    }

    void finish(EventReminderPlanner.Reminder reminder, String status, int attempts, Instant retryAt) {
        jdbc.update("UPDATE event_reminder SET status = ?, attempt_count = ?, next_attempt_at = ? WHERE booking_id = ? AND event_start = ?",
                status, attempts, retryAt == null ? null : Timestamp.from(retryAt), reminder.bookingId(), Timestamp.from(reminder.eventStart()));
    }

    record Pending(int attempts, Instant firstStartedAt) {}
}
