package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;

class EventChangeMetadataTest {

    private EventChangeNoticeRepository repository;
    private JdbcTemplate jdbc;

    private final UUID eventId = UUID.randomUUID();

    private final UUID bookingId = UUID.randomUUID();

    private final UUID customerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        var datasource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );

        var migrations = new ResourceDatabasePopulator();

        migrations.addScript(new ClassPathResource(
                "db/migration/V6__create_event_change_notice.sql"
        ));

        migrations.addScript(new ClassPathResource(
                "db/migration/V9__add_event_change_metadata.sql"
        ));

        migrations.addScript(new ClassPathResource(
                "db/migration/V10__create_event_change_version.sql"
        ));

        migrations.addScript(new ClassPathResource(
                "db/migration/V12__add_notification_schedule_version.sql"
        ));

        migrations.execute(datasource);

        jdbc = new JdbcTemplate(datasource);

        repository = new EventChangeNoticeRepository(jdbc);
    }

    @Test
    void storesEventVersionAndPreventsDuplicateUpdate() {

        Instant start =
                Instant.parse("2030-06-01T10:00:00Z");

        Instant end =
                Instant.parse("2030-06-01T12:00:00Z");

        var venue = new EventChangePlanner.VenueSnapshot(
                1L, "Salle A"
        );

        var previous = new EventChangePlanner.EventSnapshot(
                eventId, start, end, venue, "PUBLISHED"
        );

        var current = new EventChangePlanner.EventSnapshot(
                eventId,
                start.plusSeconds(3600),
                end.plusSeconds(3600),
                venue,
                "PUBLISHED"
        );

        var change = new EventChangePlanner()
                .detect(previous, current)
                .orElseThrow();

        var booking = new EventReminderPlanner.BookingSnapshot(
                bookingId,
                customerId,
                eventId,
                "CONFIRMED"
        );

        UUID messageId = UUID.randomUUID();

        assertTrue(repository.enqueueUpdated(
                messageId, 7L, change, booking
        ));

        assertFalse(repository.enqueueUpdated(
                messageId, 7L, change, booking
        ));

        var metadata = repository.findMetadata(
                messageId, bookingId
        ).orElseThrow();

        assertEquals("UPDATED", metadata.type());
        assertEquals(Long.valueOf(7), metadata.eventVersion());
    }

    @Test
    void storesCancellationWithoutRequiringConfirmedBooking() {

        UUID cancellationId = UUID.randomUUID();

        assertTrue(repository.enqueueCancellation(
                cancellationId,
                bookingId,
                customerId,
                eventId
        ));

        var metadata = repository.findMetadata(
                cancellationId, bookingId
        ).orElseThrow();

        assertEquals("CANCELLED", metadata.type());
        assertNull(metadata.eventVersion());
    }

    @Test
    void preventsDuplicateCancellationNotification() {

        UUID cancellationId = UUID.randomUUID();

        assertTrue(repository.enqueueCancellation(
                cancellationId,
                bookingId,
                customerId,
                eventId
        ));

        assertFalse(repository.enqueueCancellation(
                cancellationId,
                bookingId,
                customerId,
                eventId
        ));

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_change_notice",
                Integer.class
        );

        assertEquals(1, count);
    }

    @Test
    void supportsSeveralRecipientsForSameCancellation() {

        UUID cancellationId = UUID.randomUUID();

        assertTrue(repository.enqueueCancellation(
                cancellationId,
                bookingId,
                customerId,
                eventId
        ));

        assertTrue(repository.enqueueCancellation(
                cancellationId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                eventId
        ));

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_change_notice",
                Integer.class
        );

        assertEquals(2, count);
    }

    private EventReminderPlanner.BookingSnapshot scheduleBooking() {
        return new EventReminderPlanner.BookingSnapshot(
                bookingId, customerId, eventId, "CONFIRMED"
        );
    }

    private EventChangePlanner.EventSnapshot currentSchedule() {
        return new EventChangePlanner.EventSnapshot(
                eventId,
                Instant.parse("2030-06-05T18:00:00Z"),
                Instant.parse("2030-06-05T20:00:00Z"),
                new EventChangePlanner.VenueSnapshot(
                        2L, "Salle B"
                ),
                "PUBLISHED"
        );
    }

    @Test
    void storesCompleteScheduleAndPreventsDuplicate() {
        UUID changeId = UUID.randomUUID();

        assertTrue(repository.enqueueScheduleUpdated(
                changeId, 8L, 4L,
                currentSchedule(), scheduleBooking()
        ));

        assertFalse(repository.enqueueScheduleUpdated(
                UUID.randomUUID(), 8L, 4L,
                currentSchedule(), scheduleBooking()
        ));

        var metadata = repository.findMetadata(
                changeId, bookingId
        ).orElseThrow();

        assertEquals("UPDATED", metadata.type());
        assertEquals(Long.valueOf(8L), metadata.eventVersion());
        assertEquals(Long.valueOf(4L), metadata.scheduleVersion());

        String body = jdbc.queryForObject(
                "SELECT body FROM event_change_notice WHERE change_id = ?",
                String.class,
                changeId
        );

        assertNotNull(body);
        assertTrue(body.contains("2030-06-05T18:00:00Z"));
        assertTrue(body.contains("2030-06-05T20:00:00Z"));
        assertTrue(body.contains("Salle B"));

        assertEquals(
                Integer.valueOf(1),
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM event_change_notice",
                        Integer.class
                )
        );
    }

    @Test
    void detectsNewerScheduleOnlyForSameBooking() {
        assertTrue(repository.enqueueScheduleUpdated(
                UUID.randomUUID(), 8L, 4L,
                currentSchedule(), scheduleBooking()
        ));

        assertFalse(repository.hasNewerScheduleNotice(
                eventId, bookingId, 4L
        ));

        assertTrue(repository.enqueueScheduleUpdated(
                UUID.randomUUID(), 9L, 5L,
                currentSchedule(), scheduleBooking()
        ));

        assertTrue(repository.hasNewerScheduleNotice(
                eventId, bookingId, 4L
        ));

        assertFalse(repository.hasNewerScheduleNotice(
                eventId, bookingId, 5L
        ));

        assertFalse(repository.hasNewerScheduleNotice(
                eventId, UUID.randomUUID(), 4L
        ));
    }

}