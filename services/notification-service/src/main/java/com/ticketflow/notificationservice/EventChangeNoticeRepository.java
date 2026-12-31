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

    public boolean enqueueUpdated(
            UUID messageId,
            long eventVersion,
            EventChangePlanner.Change change,
            EventReminderPlanner.BookingSnapshot booking
    ) {
        if (eventVersion < 0) {
            throw new IllegalArgumentException("Invalid event version");
        }

        if (change.kinds().contains(EventChangePlanner.Kind.CANCELLED)) {
            throw new IllegalArgumentException("Expected event update");
        }

        var draft = planner.draft(change, booking);

        if (draft.isEmpty()) {
            return false;
        }

        return jdbc.update("""
                INSERT INTO event_change_notice (
                    change_id, booking_id, customer_id,
                    event_id, subject, body,
                    notice_type, event_version
                )
                VALUES (?, ?, ?, ?, ?, ?, 'UPDATED', ?)
                ON CONFLICT DO NOTHING
                """,
                messageId,
                booking.bookingId(),
                booking.customerId(),
                change.eventId(),
                draft.get().subject(),
                draft.get().body(),
                eventVersion
        ) == 1;
    }

    /**
     * The caller must obtain these identities from the durable
     * cancellation recipient list exposed by Booking.
     */
    public boolean enqueueCancellation(
            UUID cancellationId,
            UUID bookingId,
            UUID customerId,
            UUID eventId
    ) {
        java.util.Objects.requireNonNull(cancellationId);
        java.util.Objects.requireNonNull(bookingId);
        java.util.Objects.requireNonNull(customerId);
        java.util.Objects.requireNonNull(eventId);

        String subject = "Annulation de votre événement — TicketFlow";

        String body = "Bonjour,\n\n"
                + "Nous vous informons que l'événement associé à votre réservation "
                + "a été annulé.\n\n"
                + "Référence de réservation : " + bookingId + "\n\n"
                + "Nous vous remercions pour votre compréhension.\n\n"
                + "L'équipe TicketFlow.";

        return jdbc.update("""
                INSERT INTO event_change_notice (
                    change_id, booking_id, customer_id,
                    event_id, subject, body, notice_type
                )
                VALUES (?, ?, ?, ?, ?, ?, 'CANCELLED')
                ON CONFLICT DO NOTHING
                """,
                cancellationId,
                bookingId,
                customerId,
                eventId,
                subject,
                body
        ) == 1;
    }

    Optional<NoticeMetadata> findMetadata(
            UUID changeId,
            UUID bookingId
    ) {
        return jdbc.query("""
                SELECT notice_type, event_version, schedule_version
                FROM event_change_notice
                WHERE change_id = ? AND booking_id = ?
                """,
                (row, index) -> new NoticeMetadata(
                        row.getString("notice_type"),
                        row.getObject("event_version", Long.class),
                        row.getObject("schedule_version", Long.class)
                ),
                changeId,
                bookingId
        ).stream().findFirst();
    }

    record NoticeMetadata(
            String type,
            Long eventVersion,
            Long scheduleVersion
    ) {
        NoticeMetadata(String type, Long eventVersion) {
            this(type, eventVersion, null);
        }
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

    public boolean enqueueScheduleUpdated(
            UUID changeId,
            long eventVersion,
            long scheduleVersion,
            EventChangePlanner.EventSnapshot current,
            EventReminderPlanner.BookingSnapshot booking
    ) {
        if (eventVersion < 0 || scheduleVersion < 0) {
            throw new IllegalArgumentException("Invalid schedule version");
        }

        var draft = planner.draftCurrentSchedule(current, booking);

        if (draft.isEmpty()) {
            return false;
        }

        return jdbc.update("""
                INSERT INTO event_change_notice (
                    change_id, booking_id, customer_id,
                    event_id, subject, body,
                    notice_type, event_version, schedule_version
                )
                VALUES (?, ?, ?, ?, ?, ?, 'UPDATED', ?, ?)
                ON CONFLICT DO NOTHING
                """,
                changeId,
                booking.bookingId(),
                booking.customerId(),
                current.eventId(),
                draft.get().subject(),
                draft.get().body(),
                eventVersion,
                scheduleVersion
        ) == 1;
    }


    public boolean hasNewerScheduleNotice(
            UUID eventId,
            UUID bookingId,
            long scheduleVersion
    ) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM event_change_notice
                WHERE event_id = ?
                  AND booking_id = ?
                  AND notice_type = 'UPDATED'
                  AND schedule_version > ?
                """,
                Long.class,
                eventId,
                bookingId,
                scheduleVersion
        );

        return count != null && count > 0;
    }

}
