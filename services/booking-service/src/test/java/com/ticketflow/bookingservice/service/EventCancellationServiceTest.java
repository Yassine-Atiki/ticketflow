package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.persistence.EventCancellationRepository;
import com.ticketflow.bookingservice.persistence.EventBookingGuard;

import java.time.Instant;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class EventCancellationServiceTest {

    private static final GenericContainer<?> postgres =
            new GenericContainer<>(
                    DockerImageName.parse("postgres:17")
            )
            .withEnv("POSTGRES_DB", "booking_test")
            .withEnv("POSTGRES_USER", "booking_test")
            .withEnv("POSTGRES_PASSWORD", "booking_test")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(
                    ".*database system is ready to accept connections.*\\s",
                    2
            ));

    private static JdbcTemplate jdbc;
    private static TransactionTemplate tx;

    private EventCancellationService service;
    private EventCancellationRepository cancellations;

    private UUID eventId;
    private UUID cancellationId;

    private final Instant now =
            Instant.parse("2030-06-01T10:00:00Z");

    @BeforeAll
    static void startDatabase() {
        postgres.start();

        var datasource = new DriverManagerDataSource(
                "jdbc:postgresql://"
                        + postgres.getHost()
                        + ":"
                        + postgres.getMappedPort(5432)
                        + "/booking_test",
                "booking_test",
                "booking_test"
        );

        Flyway.configure()
                .dataSource(datasource)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        jdbc = new JdbcTemplate(datasource);

        tx = new TransactionTemplate(
                new DataSourceTransactionManager(datasource)
        );
    }

    @AfterAll
    static void stopDatabase() {
        postgres.stop();
    }

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();
        cancellationId = UUID.randomUUID();

        cancellations = new EventCancellationRepository(jdbc);

        service = new EventCancellationService(
                mock(BookingRepository.class),
                cancellations,
                jdbc,
                new EventBookingGuard(jdbc)
        );
    }

    private boolean register() {
        return Boolean.TRUE.equals(
                tx.execute(status -> service.register(
                        cancellationId,
                        eventId,
                        "correlation-test",
                        now
                ))
        );
    }

    private boolean complete() {
        return Boolean.TRUE.equals(
                tx.execute(status -> service.completeCancellation(
                        cancellationId,
                        eventId,
                        now.plusSeconds(60)
                ))
        );
    }

    private String cancellationStatus() {
        return cancellations.findStatus(
                eventId, cancellationId
        ).orElseThrow();
    }

    private long outboxCount() {
        return jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_outbox
                WHERE cancellation_id = ?
                """, Long.class, cancellationId);
    }

    @Test
    void registersCancellation() {
        assertTrue(register());
        assertEquals("PENDING", cancellationStatus());
        assertEquals(0L, outboxCount());
    }

    @Test
    void duplicateRegistrationIsIdempotent() {
        assertTrue(register());
        assertFalse(register());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                """, Long.class, cancellationId));
    }

    @Test
    void rejectsConflictingCancellationIdentity() {
        assertTrue(register());

        assertThrows(IllegalStateException.class, () ->
                tx.execute(status -> service.register(
                        cancellationId,
                        eventId,
                        "different-correlation",
                        now
                ))
        );

        assertEquals("PENDING", cancellationStatus());
    }

    @Test
    void completesEmptyEventAndCreatesExactlyOneOutboxMessage() {
        assertTrue(register());
        assertTrue(complete());

        assertEquals("COMPLETED", cancellationStatus());
        assertEquals(1L, outboxCount());

        assertEquals(
                "BookingEventCancellationCompleted",
                jdbc.queryForObject("""
                        SELECT event_type
                        FROM booking_event_cancellation_outbox
                        WHERE cancellation_id = ?
                        """, String.class, cancellationId)
        );

        assertEquals(
                cancellationId.toString(),
                jdbc.queryForObject("""
                        SELECT payload -> 'payload'
                                       ->> 'cancellationId'
                        FROM booking_event_cancellation_outbox
                        WHERE cancellation_id = ?
                        """, String.class, cancellationId)
        );

        assertEquals(
                eventId.toString(),
                jdbc.queryForObject("""
                        SELECT payload ->> 'aggregateId'
                        FROM booking_event_cancellation_outbox
                        WHERE cancellation_id = ?
                        """, String.class, cancellationId)
        );

        assertEquals(
                "correlation-test",
                jdbc.queryForObject("""
                        SELECT payload ->> 'correlationId'
                        FROM booking_event_cancellation_outbox
                        WHERE cancellation_id = ?
                        """, String.class, cancellationId)
        );

        assertFalse(complete());
        assertEquals(1L, outboxCount());
    }

    @Test
    void rollbackPreservesPendingStateAndRemovesOutboxMessage() {
        assertTrue(register());

        tx.executeWithoutResult(status -> {
            assertTrue(service.completeCancellation(
                    cancellationId,
                    eventId,
                    now.plusSeconds(60)
            ));

            status.setRollbackOnly();
        });

        assertEquals("PENDING", cancellationStatus());
        assertEquals(0L, outboxCount());

        assertTrue(complete());
        assertEquals("COMPLETED", cancellationStatus());
        assertEquals(1L, outboxCount());
    }

    @Test
    void unknownCancellationCannotBeCompleted() {
        assertFalse(complete());
        assertEquals(0L, outboxCount());
    }

    private void verifyConcurrentOperations(
            java.util.function.Supplier<Boolean> operation
    ) throws Exception {

        var executor = java.util.concurrent.Executors
                .newFixedThreadPool(2);

        var firstReady = new java.util.concurrent.CountDownLatch(1);
        var releaseFirst = new java.util.concurrent.CountDownLatch(1);

        var secondPid =
                new java.util.concurrent.CompletableFuture<Integer>();

        try {
            var first = executor.submit(() ->
                    tx.execute(status -> {
                        boolean result = operation.get();

                        firstReady.countDown();

                        try {
                            if (!releaseFirst.await(
                                    15,
                                    java.util.concurrent.TimeUnit.SECONDS
                            )) {
                                throw new IllegalStateException(
                                        "First transaction timed out"
                                );
                            }
                        } catch (InterruptedException error) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(error);
                        }

                        return result;
                    })
            );

            assertTrue(firstReady.await(
                    10, java.util.concurrent.TimeUnit.SECONDS
            ));

            var second = executor.submit(() ->
                    tx.execute(status -> {
                        jdbc.execute("SET LOCAL lock_timeout = '15s'");

                        secondPid.complete(jdbc.queryForObject(
                                "SELECT pg_backend_pid()",
                                Integer.class
                        ));

                        return operation.get();
                    })
            );

            int pid = secondPid.get(
                    5, java.util.concurrent.TimeUnit.SECONDS
            );

            boolean blocked = false;

            long deadline = System.nanoTime()
                    + java.time.Duration.ofSeconds(5).toNanos();

            while (System.nanoTime() < deadline) {
                blocked = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM pg_stat_activity
                            WHERE pid = ?
                              AND wait_event_type = 'Lock'
                        )
                        """, Boolean.class, pid));

                if (blocked) {
                    break;
                }

                Thread.sleep(50);
            }

            // PostgreSQL must report a real lock wait.
            assertTrue(blocked,
                    "Second transaction must wait for the first");

            releaseFirst.countDown();

            assertTrue(first.get(
                    10, java.util.concurrent.TimeUnit.SECONDS
            ));

            assertFalse(second.get(
                    10, java.util.concurrent.TimeUnit.SECONDS
            ));

        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(
                    20, java.util.concurrent.TimeUnit.SECONDS
            );
        }
    }

    @Test
    void concurrentRegistrationsCreateOnlyOneCancellation()
            throws Exception {

        verifyConcurrentOperations(this::register);

        assertEquals("PENDING", cancellationStatus());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                """, Long.class, cancellationId));
    }

    @Test
    void concurrentCompletionsCreateOnlyOneOutboxMessage()
            throws Exception {

        assertTrue(register());

        verifyConcurrentOperations(this::complete);

        assertEquals("COMPLETED", cancellationStatus());
        assertEquals(1L, outboxCount());
    }

    private UUID createUnfinishedAttempt(
            UUID holdEventId,
            UUID releaseEventId
    ) {
        UUID bookingId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO booking_attempt (
                    customer_id,
                    idempotency_key,
                    booking_id,
                    request_fingerprint,
                    hold_event_id,
                    release_event_id
                )
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                "saga-" + bookingId,
                bookingId,
                "a".repeat(64),
                holdEventId,
                releaseEventId
        );

        return bookingId;
    }

    @Test
    void unfinishedAttemptMustBeReleasedBeforeCompletion() {
        UUID bookingId = createUnfinishedAttempt(eventId, null);

        assertTrue(register());

        assertFalse(complete());

        int prepared = tx.execute(status ->
                service.preparePendingAttempts(
                        cancellationId, eventId
                )
        );

        assertEquals(1, prepared);

        assertEquals(eventId, jdbc.queryForObject("""
                SELECT release_event_id
                FROM booking_attempt
                WHERE booking_id = ?
                """, UUID.class, bookingId));

        // Replaying preparation must not create another operation.
        int preparedAgain = tx.execute(status ->
                service.preparePendingAttempts(
                        cancellationId, eventId
                )
        );

        assertEquals(0, preparedAgain);

        assertFalse(complete());
        assertEquals(0L, outboxCount());

        // Simulate confirmed successful release by the recovery worker.
        jdbc.update("""
                UPDATE booking_attempt
                SET released_at = CURRENT_TIMESTAMP
                WHERE booking_id = ?
                """, bookingId);

        assertTrue(complete());
        assertEquals("COMPLETED", cancellationStatus());
        assertEquals(1L, outboxCount());
    }

    @Test
    void releasePendingWithoutHoldEventAlsoBlocksCompletion() {
        UUID bookingId = createUnfinishedAttempt(null, eventId);

        assertTrue(register());

        assertFalse(complete());
        assertEquals("PENDING", cancellationStatus());
        assertEquals(0L, outboxCount());

        jdbc.update("""
                UPDATE booking_attempt
                SET released_at = CURRENT_TIMESTAMP
                WHERE booking_id = ?
                """, bookingId);

        assertTrue(complete());
        assertEquals("COMPLETED", cancellationStatus());
        assertEquals(1L, outboxCount());
    }

}
