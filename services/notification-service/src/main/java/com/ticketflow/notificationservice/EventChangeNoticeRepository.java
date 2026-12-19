package com.ticketflow.notificationservice;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class EventChangeNoticeRepository {
    private final JdbcTemplate jdbc;
    private final EventChangePlanner planner = new EventChangePlanner();

    public EventChangeNoticeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean enqueue(UUID changeId, EventChangePlanner.Change change, EventReminderPlanner.BookingSnapshot booking) {
        var draft = planner.draft(change, booking);
        if (draft.isEmpty()) return false;
        return jdbc.update("""
                INSERT INTO event_change_notice (change_id, booking_id, customer_id, event_id, subject, body)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, changeId, booking.bookingId(), booking.customerId(), change.eventId(), draft.get().subject(), draft.get().body()) == 1;
    }

    List<Key> findDue(Instant now) {
        return jdbc.query("""
                SELECT change_id, booking_id FROM event_change_notice
                WHERE status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY next_attempt_at, change_id, booking_id LIMIT 50
                """, (row, i) -> new Key(row.getObject("change_id", UUID.class), row.getObject("booking_id", UUID.class)), Timestamp.from(now));
    }

    void markStarted(Key key, Instant now) {
        jdbc.update("""
                UPDATE event_change_notice SET first_delivery_started_at = ?
                WHERE change_id = ? AND booking_id = ? AND status = 'PENDING' AND next_attempt_at <= ?
                AND first_delivery_started_at IS NULL
                """, Timestamp.from(now), key.changeId(), key.bookingId(), Timestamp.from(now));
    }

    Optional<Pending> lockDue(Key key, Instant now) {
        return jdbc.query("""
                SELECT customer_id, event_id, subject, body, attempt_count, first_delivery_started_at FROM event_change_notice
                WHERE change_id = ? AND booking_id = ? AND status = 'PENDING' AND next_attempt_at <= ?
                AND first_delivery_started_at IS NOT NULL FOR UPDATE
                """, (row, i) -> new Pending(row.getObject("customer_id", UUID.class), row.getObject("event_id", UUID.class),
                row.getString("subject"), row.getString("body"), row.getInt("attempt_count"), row.getTimestamp("first_delivery_started_at").toInstant()),
                key.changeId(), key.bookingId(), Timestamp.from(now)).stream().findFirst();
    }

    void finish(Key key, String status, int attempts, Instant retryAt) {
        jdbc.update("UPDATE event_change_notice SET status = ?, attempt_count = ?, next_attempt_at = ? WHERE change_id = ? AND booking_id = ?",
                status, attempts, Timestamp.from(retryAt), key.changeId(), key.bookingId());
    }

    record Key(UUID changeId, UUID bookingId) {}
    record Pending(UUID customerId, UUID eventId, String subject, String body, int attempts, Instant firstStartedAt) {}
}
