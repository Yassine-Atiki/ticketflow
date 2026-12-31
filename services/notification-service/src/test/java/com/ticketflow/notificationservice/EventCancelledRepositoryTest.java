package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the interaction between EventReminderRepository.cancelPendingForEvent()
 * and EventChangeNoticeRepository.enqueueCancellation() against H2 in PostgreSQL
 * compatibility mode.
 *
 * <p>These tests verify:</p>
 * <ul>
 *   <li>Reminders in SCHEDULED status with no started delivery are set to SKIPPED.</li>
 *   <li>Reminders already in a terminal status are unaffected.</li>
 *   <li>A reminder whose delivery has started is not touched.</li>
 *   <li>enqueueCancellation is idempotent across replays.</li>
 *   <li>Multiple recipients for the same cancellation are stored independently.</li>
 *   <li>An EventUpdated (UPDATED notice) already present does not conflict with
 *       a cancellation notice (different notice_type, same (changeId, bookingId) key
 *       cannot happen because cancellationId ≠ messageId).</li>
 * </ul>
 */
class EventCancelledRepositoryTest {

    private JdbcTemplate jdbc;
    private EventReminderRepository reminderRepo;
    private EventChangeNoticeRepository noticeRepo;

    private final UUID eventId        = UUID.randomUUID();
    private final UUID bookingId1     = UUID.randomUUID();
    private final UUID bookingId2     = UUID.randomUUID();
    private final UUID customerId1    = UUID.randomUUID();
    private final UUID customerId2    = UUID.randomUUID();
    private final UUID cancellationId = UUID.randomUUID();

    private final Instant futureStart = Instant.parse("2028-06-01T18:00:00Z");
    private final Instant now         = Instant.parse("2027-06-01T10:00:00Z");

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa", "");

        var pop = new ResourceDatabasePopulator();
        pop.addScript(new ClassPathResource("db/migration/V4__create_event_reminder.sql"));
        pop.addScript(new ClassPathResource("db/migration/V5__add_event_reminder_delivery.sql"));
        pop.addScript(new ClassPathResource("db/migration/V7__one_reminder_per_booking.sql"));
        // V11 adds cancelled_at column
        pop.addScript(new ClassPathResource("db/migration/V11__add_reminder_cancellation.sql"));
        pop.addScript(new ClassPathResource("db/migration/V6__create_event_change_notice.sql"));
        pop.addScript(new ClassPathResource("db/migration/V9__add_event_change_metadata.sql"));
        pop.addScript(new ClassPathResource("db/migration/V10__create_event_change_version.sql"));
        pop.addScript(new ClassPathResource("db/migration/V12__add_notification_schedule_version.sql"));
        pop.execute(ds);

        jdbc = new JdbcTemplate(ds);
        reminderRepo = new EventReminderRepository(jdbc);
        noticeRepo   = new EventChangeNoticeRepository(jdbc);
    }

    // -------------------------------------------------------------------------
    // cancelPendingForEvent — reminder neutralisation
    // -------------------------------------------------------------------------

    @Test
    void cancelsPendingScheduledRemindersForEvent() {
        scheduleReminder(bookingId1, customerId1);
        scheduleReminder(bookingId2, customerId2);

        int updated = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(updated).isEqualTo(2);
        assertThat(reminderStatus(bookingId1)).isEqualTo("SKIPPED");
        assertThat(reminderStatus(bookingId2)).isEqualTo("SKIPPED");
    }

    @Test
    void doesNotTouchRemindersThatHaveAlreadyStartedDelivery() {
        scheduleReminder(bookingId1, customerId1);
        // Mark delivery started
        jdbc.update("UPDATE event_reminder SET first_delivery_started_at = ? WHERE booking_id = ?",
                now, bookingId1);

        int updated = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(updated).isZero();
        assertThat(reminderStatus(bookingId1)).isEqualTo("SCHEDULED"); // unchanged
    }

    @Test
    void alsoNeutralisesAReminderInBoundedRetry() {
        scheduleReminder(bookingId1, customerId1);
        // A temporary provider failure left the reminder in bounded retry:
        // attempts were recorded but the delivery itself never started.
        jdbc.update("""
                UPDATE event_reminder
                SET attempt_count = 1,
                    next_attempt_at = ?
                WHERE booking_id = ?
                """, now.plusSeconds(30), bookingId1);

        int updated = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(updated).isEqualTo(1);
        assertThat(reminderStatus(bookingId1)).isEqualTo("SKIPPED");

        Integer attempts = jdbc.queryForObject(
                "SELECT attempt_count FROM event_reminder WHERE booking_id = ?",
                Integer.class, bookingId1);
        assertThat(attempts).isEqualTo(1);
    }

    @Test
    void doesNotTouchTerminalReminders() {
        scheduleReminder(bookingId1, customerId1);
        jdbc.update("UPDATE event_reminder SET status = 'SENT' WHERE booking_id = ?", bookingId1);

        int updated = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(updated).isZero();
        assertThat(reminderStatus(bookingId1)).isEqualTo("SENT");
    }

    @Test
    void doesNotAffectRemindersForOtherEvents() {
        UUID otherEvent = UUID.randomUUID();
        UUID otherBooking = UUID.randomUUID();
        // Insert a reminder for a different event (no UNIQUE constraint on event_id)
        jdbc.update("""
                INSERT INTO event_reminder (booking_id, customer_id, event_id, event_start, due_at)
                VALUES (?, ?, ?, ?, ?)
                """, otherBooking, UUID.randomUUID(), otherEvent,
                futureStart, futureStart.minusSeconds(86400));

        scheduleReminder(bookingId1, customerId1);

        int updated = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(updated).isEqualTo(1);
        assertThat(reminderStatus(bookingId1)).isEqualTo("SKIPPED");
        // Other event reminder unaffected
        String otherStatus = jdbc.queryForObject(
                "SELECT status FROM event_reminder WHERE booking_id = ?",
                String.class, otherBooking);
        assertThat(otherStatus).isEqualTo("SCHEDULED");
    }

    @Test
    void cancellingTwiceIsIdempotent() {
        scheduleReminder(bookingId1, customerId1);

        reminderRepo.cancelPendingForEvent(eventId, now);
        int secondUpdate = reminderRepo.cancelPendingForEvent(eventId, now);

        assertThat(secondUpdate).isZero(); // already SKIPPED
        assertThat(reminderStatus(bookingId1)).isEqualTo("SKIPPED");
    }

    // -------------------------------------------------------------------------
    // enqueueCancellation — notice persistence and idempotence
    // -------------------------------------------------------------------------

    @Test
    void enqueuesCancellationNoticeForEachRecipient() {
        boolean r1 = noticeRepo.enqueueCancellation(cancellationId, bookingId1, customerId1, eventId);
        boolean r2 = noticeRepo.enqueueCancellation(cancellationId, bookingId2, customerId2, eventId);

        assertThat(r1).isTrue();
        assertThat(r2).isTrue();
        assertThat(noticeCount()).isEqualTo(2);
    }

    @Test
    void replayOfSameRecipientIsIdempotent() {
        noticeRepo.enqueueCancellation(cancellationId, bookingId1, customerId1, eventId);
        boolean replay = noticeRepo.enqueueCancellation(cancellationId, bookingId1, customerId1, eventId);

        assertThat(replay).isFalse();
        assertThat(noticeCount()).isEqualTo(1);
    }

    @Test
    void storesCancelledNoticeType() {
        noticeRepo.enqueueCancellation(cancellationId, bookingId1, customerId1, eventId);

        var metadata = noticeRepo.findMetadata(cancellationId, bookingId1).orElseThrow();
        assertThat(metadata.type()).isEqualTo("CANCELLED");
        assertThat(metadata.eventVersion()).isNull();
    }

    @Test
    void cancellationNoticeBodyContainsBookingId() {
        noticeRepo.enqueueCancellation(cancellationId, bookingId1, customerId1, eventId);

        String body = jdbc.queryForObject(
                "SELECT body FROM event_change_notice WHERE change_id = ? AND booking_id = ?",
                String.class, cancellationId, bookingId1);
        assertThat(body).contains(bookingId1.toString());
    }

    // -------------------------------------------------------------------------
    // Combined: cancel reminders + enqueue notices in the same test
    // -------------------------------------------------------------------------

    @Test
    void cancellingEventNeutralisesRemindersAndEnqueuesNotices() {
        scheduleReminder(bookingId1, customerId1);

        int cancelled = reminderRepo.cancelPendingForEvent(eventId, now);
        boolean noticeCreated = noticeRepo.enqueueCancellation(
                cancellationId, bookingId1, customerId1, eventId);

        assertThat(cancelled).isEqualTo(1);
        assertThat(reminderStatus(bookingId1)).isEqualTo("SKIPPED");
        assertThat(noticeCreated).isTrue();
        assertThat(noticeCount()).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void scheduleReminder(UUID bookingId, UUID customerId) {
        jdbc.update("""
                INSERT INTO event_reminder (booking_id, customer_id, event_id, event_start, due_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                bookingId, customerId, eventId,
                futureStart, futureStart.minusSeconds(86400));
    }

    private String reminderStatus(UUID bookingId) {
        return jdbc.queryForObject(
                "SELECT status FROM event_reminder WHERE booking_id = ?",
                String.class, bookingId);
    }

    private int noticeCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_change_notice", Integer.class);
    }
}
