package com.ticketflow.notificationservice;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import static org.assertj.core.api.Assertions.assertThat;

class EventReminderRepositoryTest {
    private EmbeddedDatabase db;
    private JdbcTemplate jdbc;
    private EventReminderRepository repository;
    private final Instant start = Instant.parse("2027-02-10T18:00:00Z");
    private final Instant due = start.minus(Duration.ofHours(24));
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void setup() {
        db = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName("reminders-" + UUID.randomUUID() + ";MODE=PostgreSQL")
                .addScript("db/migration/V4__create_event_reminder.sql")
                .addScript("db/migration/V5__add_event_reminder_delivery.sql")
.addScript("db/migration/V7__one_reminder_per_booking.sql")
.build();
        jdbc = new JdbcTemplate(db);
        repository = new EventReminderRepository(jdbc);
    }

    @AfterEach
    void close() { db.shutdown(); }

    @Test
    void storesOnlyOneReminderForTheSameBookingAndEventStart() {
        var reminder = reminder(start, due);
        assertThat(repository.schedule(reminder)).isTrue();
        assertThat(repository.schedule(reminder)).isFalse();
        assertThat(repository.findDue(due, 10)).containsExactly(reminder);
    }

    @Test
    void onlyReturnsDueRemindersBeforeTheEventStarts() {
        var reminder = reminder(start, due);
        repository.schedule(reminder);
        assertThat(repository.findDue(due.minusSeconds(1), 10)).isEmpty();
        assertThat(repository.findDue(due, 10)).containsExactly(reminder);
        assertThat(repository.findDue(start, 10)).isEmpty();
        assertThat(repository.expire(start)).isEqualTo(1);
        assertThat(repository.expire(start)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM event_reminder", String.class)).isEqualTo("EXPIRED");
    }

    @Test
void reschedulesExistingReminderWithoutCreatingDuplicate() {

    var original = reminder(start, due);

    var revised = reminder(
            start.plus(Duration.ofDays(2)),
            due.plus(Duration.ofDays(2))
    );

    assertThat(repository.schedule(original)).isTrue();
    assertThat(repository.schedule(revised)).isFalse();

    assertThat(repository.reschedule(original, revised)).isTrue();

    assertThat(repository.findDue(due, 10)).isEmpty();

    assertThat(
            repository.findDue(revised.dueAt(), 10)
    ).containsExactly(revised);

    assertThat(
            jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_reminder",
                    Integer.class
            )
    ).isEqualTo(1);
}
    @Test
    void sendsDueReminderOnceWithSimulatedServices() {
        repository.schedule(reminder(start, due));
        var sent = new java.util.ArrayList<UUID>();
        var worker = worker(due, true, "CONFIRMED", (key, email) -> {
            assertThat(email.to()).isEqualTo("client@example.test");
            assertThat(email.subject()).contains("Rappel");
            sent.add(key);
        });
        worker.processDue();
        worker.processDue();
        assertThat(sent).hasSize(1);
        assertThat(status()).isEqualTo("SENT");
    }

    @Test
    void skipsReminderWhenPreferencesChanged() {
        repository.schedule(reminder(start, due));
        worker(due, false, "CONFIRMED", (key, email) -> { throw new AssertionError("Unexpected send"); }).processDue();
        assertThat(status()).isEqualTo("SKIPPED");
    }

    @Test
    void skipsCancelledReservation() {
        repository.schedule(reminder(start, due));
        worker(due, true, "CANCELLED", (key, email) -> { throw new AssertionError("Unexpected send"); }).processDue();
        assertThat(status()).isEqualTo("SKIPPED");
    }

    @Test
    void retriesWithStableKeyAndStopsAfterThreeFailures() {
        repository.schedule(reminder(start, due));
        var keys = new java.util.ArrayList<UUID>();
        BookingConfirmationDelivery.EmailSender sender = (key, email) -> {
            keys.add(key);
            throw new IllegalStateException("Unavailable");
        };
        worker(due, true, "CONFIRMED", sender).processDue();
        worker(due.plusSeconds(1), true, "CONFIRMED", sender).processDue();
        assertThat(keys).hasSize(1);
        worker(due.plusSeconds(30), true, "CONFIRMED", sender).processDue();
        worker(due.plusSeconds(60), true, "CONFIRMED", sender).processDue();
        worker(due.plusSeconds(90), true, "CONFIRMED", sender).processDue();
        assertThat(keys).hasSize(3).containsOnly(keys.getFirst());
        assertThat(status()).isEqualTo("FAILED");
    }

    private EventReminderWorker worker(Instant now, boolean enabled, String bookingStatus,
                                       BookingConfirmationDelivery.EmailSender sender) {
        return new EventReminderWorker(repository, reminder -> new EventReminderWorker.Context(
                new EventReminderPlanner.BookingSnapshot(bookingId, customerId, eventId, bookingStatus),
                new EventReminderPlanner.EventSnapshot(eventId, start, "PUBLISHED"), "client@example.test", enabled), sender,
                java.time.Clock.fixed(now, java.time.ZoneOffset.UTC), new org.springframework.jdbc.datasource.DataSourceTransactionManager(db));
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM event_reminder", String.class);
    }

    private EventReminderPlanner.Reminder reminder(Instant eventStart, Instant dueAt) {
        return new EventReminderPlanner.Reminder(bookingId, customerId, eventId, eventStart, dueAt);
    }

@Test
void neverReschedulesAlreadySentReminder() {

    var original = reminder(start, due);

    repository.schedule(original);

    worker(due, true, "CONFIRMED", (key, email) -> {})
            .processDue();

    assertThat(status()).isEqualTo("SENT");

    var revised = reminder(
            start.plus(Duration.ofDays(2)),
            due.plus(Duration.ofDays(2))
    );

    assertThat(repository.reschedule(original, revised)).isFalse();
    assertThat(repository.schedule(revised)).isFalse();
}
}
