package com.ticketflow.notificationservice;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;

class EventReminderReschedulingTest {

    private JdbcTemplate jdbc;
    private EventReminderRepository repository;

    private final Instant now =
            Instant.parse("2030-06-01T10:00:00Z");

    private final Instant originalStart =
            now.plus(Duration.ofHours(72));

    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        var datasource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );

        var migrations = new ResourceDatabasePopulator();

        for (String migration : new String[]{
                "V1__create_notification_request.sql",
                "V2__add_notification_delivery_attempts.sql",
                "V3__add_delivery_start_timestamp.sql",
                "V4__create_event_reminder.sql",
                "V5__add_event_reminder_delivery.sql",
                "V6__create_event_change_notice.sql",
                "V7__one_reminder_per_booking.sql",
                "V8__add_reminder_planning.sql",
                "V11__add_reminder_cancellation.sql"
        }) {
            migrations.addScript(new ClassPathResource(
                    "db/migration/" + migration
            ));
        }

        migrations.execute(datasource);

        jdbc = new JdbcTemplate(datasource);
        repository = new EventReminderRepository(jdbc);
    }

    private UUID createReminder(Instant confirmedAt) {

        UUID bookingId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO notification_request (
                    event_id, booking_id, customer_id,
                    channel, status, booking_confirmed_at,
                    reminder_plan_status
                )
                VALUES (?, ?, ?, 'EMAIL', 'SENT', ?, 'PLANNED')
                """,
                UUID.randomUUID(),
                bookingId,
                customerId,
                Timestamp.from(confirmedAt)
        );

        repository.schedule(
                new EventReminderPlanner.Reminder(
                        bookingId,
                        customerId,
                        eventId,
                        originalStart,
                        originalStart.minus(Duration.ofHours(24))
                )
        );

        return bookingId;
    }

    private String status(UUID bookingId) {
        return jdbc.queryForObject(
                "SELECT status FROM event_reminder WHERE booking_id = ?",
                String.class,
                bookingId
        );
    }

    private Instant eventStart(UUID bookingId) {
        return jdbc.queryForObject(
                "SELECT event_start FROM event_reminder WHERE booking_id = ?",
                (row, i) -> row.getTimestamp(1).toInstant(),
                bookingId
        );
    }

    @Test
    void reschedulesPendingReminderAndIgnoresReplay() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        Instant revisedStart = now.plus(Duration.ofHours(48));

        assertEquals(1,
                repository.reschedulePendingForEvent(
                        eventId, revisedStart, now));

        assertEquals(revisedStart, eventStart(bookingId));
        assertEquals("SCHEDULED", status(bookingId));

        Instant dueAt = jdbc.queryForObject(
                "SELECT due_at FROM event_reminder WHERE booking_id = ?",
                (row, i) -> row.getTimestamp(1).toInstant(),
                bookingId
        );

        assertEquals(
                revisedStart.minus(Duration.ofHours(24)),
                dueAt
        );

        assertEquals(0,
                repository.reschedulePendingForEvent(
                        eventId, revisedStart, now));
    }

    @Test
    void skipsReminderWhenNewDateIsTooCloseToConfirmation() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        Instant revisedStart = now.plus(Duration.ofHours(12));

        repository.reschedulePendingForEvent(
                eventId, revisedStart, now);

        assertEquals("SKIPPED", status(bookingId));
    }

    @Test
    void preservesAlreadySentReminder() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        jdbc.update("""
                UPDATE event_reminder
                SET status = 'SENT'
                WHERE booking_id = ?
                """, bookingId);

        assertEquals(0,
                repository.reschedulePendingForEvent(
                        eventId,
                        now.plus(Duration.ofHours(48)),
                        now
                ));

        assertEquals(originalStart, eventStart(bookingId));
        assertEquals("SENT", status(bookingId));
    }

    @Test
    void preservesReminderWhoseDeliveryHasStarted() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        jdbc.update("""
                UPDATE event_reminder
                SET first_delivery_started_at = ?
                WHERE booking_id = ?
                """, Timestamp.from(now), bookingId);

        assertEquals(0,
                repository.reschedulePendingForEvent(
                        eventId,
                        now.plus(Duration.ofHours(48)),
                        now
                ));

        assertEquals(originalStart, eventStart(bookingId));
    }

    @Test
    void skipsReminderForEventAlreadyStarted() {

        UUID bookingId = createReminder(
                now.minus(Duration.ofHours(48))
        );

        repository.reschedulePendingForEvent(
                eventId,
                now.minusSeconds(60),
                now
        );

        assertEquals("SKIPPED", status(bookingId));
    }

    @Test
    void reschedulesAReminderInBoundedRetryWhoseDeliveryHasNotStarted() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        jdbc.update("""
                UPDATE event_reminder
                SET attempt_count = 1,
                    next_attempt_at = ?
                WHERE booking_id = ?
                """, Timestamp.from(now.plusSeconds(30)), bookingId);

        Instant revisedStart = now.plus(Duration.ofHours(96));

        assertEquals(1,
                repository.reschedulePendingForEvent(
                        eventId, revisedStart, now));

        assertEquals(revisedStart, eventStart(bookingId));
        assertEquals("SCHEDULED", status(bookingId));

        Integer attempts = jdbc.queryForObject(
                "SELECT attempt_count FROM event_reminder WHERE booking_id = ?",
                Integer.class, bookingId);

        // The attempt history is preserved by the rescheduling update.
        assertEquals(1, attempts);

        var nextAttempt = jdbc.queryForObject(
                "SELECT next_attempt_at FROM event_reminder WHERE booking_id = ?",
                java.sql.Timestamp.class, bookingId);

        // The retry back-off is cleared: the new due date now drives eligibility.
        assertNull(nextAttempt);
    }

    @Test
    void severalConsecutiveStartDateChangesKeepOnlyTheLatestDate() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        Instant firstStart = now.plus(Duration.ofHours(48));
        Instant secondStart = now.plus(Duration.ofHours(120));
        Instant thirdStart = now.plus(Duration.ofHours(72));

        repository.reschedulePendingForEvent(eventId, firstStart, now);
        repository.reschedulePendingForEvent(eventId, secondStart, now);
        repository.reschedulePendingForEvent(eventId, thirdStart, now);

        assertEquals(thirdStart, eventStart(bookingId));
        assertEquals("SCHEDULED", status(bookingId));

        Instant dueAt = jdbc.queryForObject(
                "SELECT due_at FROM event_reminder WHERE booking_id = ?",
                (row, i) -> row.getTimestamp(1).toInstant(),
                bookingId
        );

        assertEquals(
                thirdStart.minus(Duration.ofHours(24)),
                dueAt
        );
    }

    @Test
    void doesNotReactivateAReminderNeutralisedByCancellation() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        jdbc.update("""
                UPDATE event_reminder
                SET status = 'SKIPPED', cancelled_at = ?
                WHERE booking_id = ?
                """, Timestamp.from(now), bookingId);

        assertEquals(0,
                repository.reschedulePendingForEvent(
                        eventId,
                        now.plus(Duration.ofHours(48)),
                        now
                ));

        assertEquals(originalStart, eventStart(bookingId));
        assertEquals("SKIPPED", status(bookingId));
    }

    @Test
    void doesNotRescheduleAReminderInRetryWhoseDeliveryHasStarted() {

        UUID bookingId = createReminder(now.minusSeconds(3600));

        jdbc.update("""
                UPDATE event_reminder
                SET attempt_count = 1,
                    first_delivery_started_at = ?
                WHERE booking_id = ?
                """, Timestamp.from(now), bookingId);

        assertEquals(0,
                repository.reschedulePendingForEvent(
                        eventId,
                        now.plus(Duration.ofHours(48)),
                        now
                ));

        assertEquals(originalStart, eventStart(bookingId));
    }
}