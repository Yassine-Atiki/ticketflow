package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

class EventSchedulePostgreSQLTest {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static EventChangeVersionRepository versions;
    private static EventChangeNoticeRepository notices;

    private final UUID eventId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    @BeforeAll
    static void setup() {
        POSTGRES.start();

        org.flywaydb.core.Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        POSTGRES.getUsername(),
                        POSTGRES.getPassword()
                )
                .locations("classpath:db/migration")
                .load()
                .migrate();

        var datasource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );

        jdbc = new JdbcTemplate(datasource);

        transaction = new TransactionTemplate(
                new DataSourceTransactionManager(datasource)
        );

        versions = new EventChangeVersionRepository(jdbc);
        notices = new EventChangeNoticeRepository(jdbc);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private EventChangePlanner.EventSnapshot schedule() {
        return new EventChangePlanner.EventSnapshot(
                eventId,
                Instant.parse("2030-06-05T18:00:00Z"),
                Instant.parse("2030-06-05T20:00:00Z"),
                new EventChangePlanner.VenueSnapshot(2L, "Salle B"),
                "PUBLISHED"
        );
    }

    private EventReminderPlanner.BookingSnapshot booking() {
        return new EventReminderPlanner.BookingSnapshot(
                bookingId, customerId, eventId, "CONFIRMED"
        );
    }

    private boolean persist(long version, long scheduleVersion) {
        return transaction.execute(status -> {

            boolean advanced = versions.advanceSchedule(
                    eventId,
                    version,
                    scheduleVersion,
                    UUID.randomUUID(),
                    Instant.now()
            );

            if (!advanced) {
                return false;
            }

            assertTrue(notices.enqueueScheduleUpdated(
                    UUID.randomUUID(),
                    version,
                    scheduleVersion,
                    schedule(),
                    booking()
            ));

            return true;
        });
    }

    private int countNotices() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_change_notice WHERE event_id = ?",
                Integer.class,
                eventId
        );
    }

    private boolean[] concurrently(
            long firstVersion,
            long firstSchedule,
            long secondVersion,
            long secondSchedule
    ) throws Exception {

        var pool = Executors.newFixedThreadPool(2);

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);

        try {
            Future<Boolean> first = pool.submit(() -> {
                ready.countDown();
                start.await();
                return persist(firstVersion, firstSchedule);
            });

            Future<Boolean> second = pool.submit(() -> {
                ready.countDown();
                start.await();
                return persist(secondVersion, secondSchedule);
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            return new boolean[]{
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            };

        } finally {
            start.countDown();
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void concurrentSameScheduleCreatesOnlyOneNotice()
            throws Exception {

        boolean[] results = concurrently(
                8L, 4L,
                8L, 4L
        );

        assertNotEquals(results[0], results[1]);

        assertEquals(1, countNotices());

        assertEquals(
                Long.valueOf(4L),
                versions.findLastScheduleVersion(eventId)
                        .orElseThrow()
        );
    }

    @Test
    void concurrentSchedulesKeepHighestVersion()
            throws Exception {

        boolean[] results = concurrently(
                8L, 4L,
                9L, 5L
        );

        assertTrue(results[1]);

        assertEquals(
                Long.valueOf(5L),
                versions.findLastScheduleVersion(eventId)
                        .orElseThrow()
        );

        assertFalse(persist(8L, 4L));

        assertTrue(notices.hasNewerScheduleNotice(
                eventId, bookingId, 4L
        ));

        assertTrue(countNotices() >= 1);
        assertTrue(countNotices() <= 2);
    }

    @Test
    void rollbackCancelsCursorAndNoticeTogether() {

        transaction.execute(status -> {

            assertTrue(versions.advanceSchedule(
                    eventId, 8L, 4L,
                    UUID.randomUUID(),
                    Instant.now()
            ));

            assertTrue(notices.enqueueScheduleUpdated(
                    UUID.randomUUID(),
                    8L, 4L,
                    schedule(), booking()
            ));

            status.setRollbackOnly();
            return null;
        });

        assertTrue(
                versions.findLastScheduleVersion(eventId).isEmpty()
        );

        assertEquals(0, countNotices());

        assertTrue(persist(8L, 4L));

        assertEquals(1, countNotices());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            booleans = {false, true}
    )
    void successiveChangesPreserveLatestCompleteSchedule(
            boolean reverseOrder
    ) {
        var events = org.mockito.Mockito.mock(
                EventNotificationLookup.class
        );

        var bookings = org.mockito.Mockito.mock(
                BookingNotificationLookup.class
        );

        var reminders = org.mockito.Mockito.mock(
                EventReminderRepository.class
        );

        Instant newStart = Instant.parse("2030-06-05T18:00:00Z");
        Instant newEnd = Instant.parse("2030-06-05T20:00:00Z");

        var snapshot =
                new com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse(
                        eventId, "PUBLISHED",
                        newStart, newEnd,
                        2L, "Salle B",
                        8L, 4L
                );

        org.mockito.Mockito.when(events.findSnapshot(eventId))
                .thenReturn(java.util.Optional.of(snapshot));

        org.mockito.Mockito.when(
                bookings.confirmedBookingsPage(eventId, 0, 50)
        ).thenReturn(
                new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                        java.util.List.of(
                                new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                                        bookingId, customerId, "CONFIRMED"
                                )
                        ),
                        0, 50, 1L, 1
                )
        );

        var processor = new EventUpdatedProcessor(
                versions, events, bookings, reminders, notices
        );

        var dateChanged = new EventUpdatedEvent(
                UUID.randomUUID(),
                eventId,
                "EventUpdated",
                Instant.now(),
                UUID.randomUUID().toString(),
                1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                new EventUpdatedEvent.DateChange(
                                        newStart.minusSeconds(86400),
                                        newStart
                                ),
                                new EventUpdatedEvent.DateChange(
                                        newEnd.minusSeconds(86400),
                                        newEnd
                                ),
                                null
                        )
                )
        );

        var venueChanged = new EventUpdatedEvent(
                UUID.randomUUID(),
                eventId,
                "EventUpdated",
                Instant.now(),
                UUID.randomUUID().toString(),
                1,
                new EventUpdatedEvent.Payload(
                        8L, 4L,
                        new EventUpdatedEvent.Changes(
                                null, null,
                                new EventUpdatedEvent.VenueChange(
                                        new EventUpdatedEvent.Venue(
                                                1L, "Salle A"
                                        ),
                                        new EventUpdatedEvent.Venue(
                                                2L, "Salle B"
                                        )
                                )
                        )
                )
        );

        var first = reverseOrder ? venueChanged : dateChanged;
        var second = reverseOrder ? dateChanged : venueChanged;

        transaction.executeWithoutResult(status ->
                processor.process(first)
        );

        transaction.executeWithoutResult(status ->
                processor.process(second)
        );

        transaction.executeWithoutResult(status ->
                processor.process(dateChanged)
        );

        assertEquals(1, countNotices());

        assertEquals(
                Long.valueOf(4L),
                versions.findLastScheduleVersion(eventId)
                        .orElseThrow()
        );

        String body = jdbc.queryForObject(
                "SELECT body FROM event_change_notice WHERE event_id = ?",
                String.class,
                eventId
        );

        assertNotNull(body);
        assertTrue(body.contains(newStart.toString()));
        assertTrue(body.contains(newEnd.toString()));
        assertTrue(body.contains("Salle B"));
    }

}
