package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class EventReminderPlanningWorkerTest {

    private EmbeddedDatabase db;
    private JdbcTemplate jdbc;
    private NotificationRequestRepository requests;
    private EventReminderRepository reminders;

    private BookingNotificationLookup bookings;
    private EventNotificationLookup events;

    private final UUID messageId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private final Instant start =
            Instant.parse("2027-02-10T18:00:00Z");

    private final Instant now =
            start.minus(Duration.ofDays(2));

    @BeforeEach
    void setup() {

        db = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("planning-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL")
                .addScript("db/migration/V1__create_notification_request.sql")
                .addScript("db/migration/V2__add_notification_delivery_attempts.sql")
                .addScript("db/migration/V3__add_delivery_start_timestamp.sql")
                .addScript("db/migration/V4__create_event_reminder.sql")
                .addScript("db/migration/V5__add_event_reminder_delivery.sql")
                .addScript("db/migration/V7__one_reminder_per_booking.sql")
                .addScript("db/migration/V8__add_reminder_planning.sql")
                .build();

        jdbc = new JdbcTemplate(db);

        requests = new NotificationRequestRepository(jdbc);
        reminders = new EventReminderRepository(jdbc);

        bookings = mock(BookingNotificationLookup.class);
        events = mock(EventNotificationLookup.class);
    }

    @AfterEach
    void close() {
        db.shutdown();
    }

    @Test
    void createsOnlyOneReminderForConfirmedBooking() {

        validSnapshots();

        enqueue(now);

        worker(now).processPending();
        worker(now).processPending();

        assertThat(status()).isEqualTo("PLANNED");
        assertThat(reminderCount()).isEqualTo(1);

        assertThat(
                reminders.findDue(
                        start.minus(Duration.ofHours(24)), 10
                )
        ).hasSize(1);

        assertThat(
                jdbc.queryForObject(
                        "SELECT status FROM notification_request",
                        String.class
                )
        ).isEqualTo("PENDING");
    }

    @Test
    void skipsLateBooking() {

        validSnapshots();

        Instant late = start.minus(Duration.ofHours(1));

        enqueue(late);

        worker(late).processPending();

        assertThat(status()).isEqualTo("SKIPPED");
        assertThat(reminderCount()).isZero();
    }

    @Test
    void retriesAUnavailableBookingService() {

        validSnapshots();

        when(bookings.findSnapshot(bookingId))
                .thenThrow(new IllegalStateException("Unavailable"))
                .thenReturn(Optional.of(bookingSnapshot()));

        enqueue(now);

        worker(now).processPending();

        assertThat(status()).isEqualTo("PENDING");
        assertThat(reminderCount()).isZero();

        worker(now.plusSeconds(30)).processPending();

        assertThat(status()).isEqualTo("PLANNED");
        assertThat(reminderCount()).isEqualTo(1);
    }

    @Test
    void stopsAfterThreePlanningFailures() {

        when(bookings.findSnapshot(bookingId))
                .thenThrow(new IllegalStateException("Unavailable"));

        enqueue(now);

        worker(now).processPending();
        worker(now.plusSeconds(30)).processPending();
        worker(now.plusSeconds(60)).processPending();
        worker(now.plusSeconds(90)).processPending();

        assertThat(status()).isEqualTo("FAILED");
        assertThat(reminderCount()).isZero();

        verify(bookings, times(3)).findSnapshot(bookingId);
    }

    @Test
    void skipsUnknownBooking() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.empty());

        enqueue(now);

        worker(now).processPending();

        assertThat(status()).isEqualTo("SKIPPED");
        assertThat(reminderCount()).isZero();
    }

    @Test
    void neverPlansWithoutConfirmationTimestamp() {

        enqueue(null);

        worker(now).processPending();

        assertThat(status()).isEqualTo("NO_TIMESTAMP");
        assertThat(reminderCount()).isZero();

        verifyNoInteractions(bookings, events);
    }

    private void validSnapshots() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(bookingSnapshot()));

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        new EventNotificationSnapshotResponse(
                                eventId,
                                "PUBLISHED",
                                start,
                                start.plus(Duration.ofHours(2)),
                                1L,
                                "Salle TicketFlow"
                        )
                ));
    }

    private BookingNotificationSnapshotResponse bookingSnapshot() {

        return new BookingNotificationSnapshotResponse(
                bookingId,
                customerId,
                eventId,
                "CONFIRMED"
        );
    }

    private void enqueue(Instant confirmedAt) {

        requests.enqueueConfirmation(
                new BookingConfirmedEvent(
                        messageId,
                        "BookingConfirmed",
                        1,
                        bookingId,
                        confirmedAt,
                        new BookingConfirmedEvent.Payload(
                                bookingId,
                                customerId
                        )
                )
        );
    }

    private EventReminderPlanningWorker worker(Instant instant) {

        return new EventReminderPlanningWorker(
                requests,
                reminders,
                bookings,
                events,
                Clock.fixed(instant, ZoneOffset.UTC),
                new DataSourceTransactionManager(db)
        );
    }

    private String status() {

        return jdbc.queryForObject(
                "SELECT reminder_plan_status FROM notification_request",
                String.class
        );
    }

    private int reminderCount() {

        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_reminder",
                Integer.class
        );
    }
}