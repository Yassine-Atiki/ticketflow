package com.ticketflow.bookingservice.persistence;

import com.ticketflow.bookingservice.web.EventCancellationInternalController;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class EventCancellationRepositoryTest {

    private JdbcTemplate jdbc;
    private EventCancellationRepository repository;
    private TransactionTemplate tx;

    private final UUID eventId = UUID.randomUUID();
    private final UUID cancellationId = UUID.randomUUID();

    private final Instant now =
            Instant.parse("2030-06-01T10:00:00Z");

    @BeforeEach
    void setUp() {

        var datasource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );

        jdbc = new JdbcTemplate(datasource);

        jdbc.execute("""
                CREATE TABLE booking (
                    id UUID PRIMARY KEY,
                    customer_id UUID NOT NULL,
                    event_id UUID NOT NULL,
                    status VARCHAR(30) NOT NULL
                )
                """);

        var migrations = new ResourceDatabasePopulator();

        migrations.addScript(new ClassPathResource(
                "db/migration/V10__create_event_cancellation.sql"
        ));

        migrations.execute(datasource);

        repository = new EventCancellationRepository(jdbc);

        tx = new TransactionTemplate(
                new DataSourceTransactionManager(datasource)
        );
    }

    private boolean register() {
        return Boolean.TRUE.equals(
                tx.execute(status ->
                        repository.register(
                                cancellationId,
                                eventId,
                                "correlation-test",
                                now
                        )
                )
        );
    }

    private UUID createBooking(String status) {

        UUID bookingId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO booking (
                    id, customer_id, event_id, status
                )
                VALUES (?, ?, ?, ?)
                """,
                bookingId,
                UUID.randomUUID(),
                eventId,
                status
        );

        return bookingId;
    }

    private boolean retain(UUID bookingId) {
        return Boolean.TRUE.equals(
                tx.execute(status ->
                        repository.retainConfirmedRecipient(
                                cancellationId, bookingId
                        )
                )
        );
    }

    @Test
    void registersCancellationIdempotently() {

        assertTrue(register());

        assertFalse(register());

        assertEquals(
                "PENDING",
                repository.findStatus(eventId, cancellationId)
                        .orElseThrow()
        );
    }

    @Test
    void retainsConfirmedRecipientsOnly() {

        register();

        UUID confirmed = createBooking("CONFIRMED");
        UUID pending = createBooking("PENDING_PAYMENT");

        assertTrue(retain(confirmed));

        assertFalse(retain(confirmed));

        assertFalse(retain(pending));
    }

    @Test
    void rollsBackRecipientRetentionWithTransaction() {

        register();

        UUID booking = createBooking("CONFIRMED");

        tx.executeWithoutResult(status -> {

            assertTrue(repository.retainConfirmedRecipient(
                    cancellationId, booking
            ));

            status.setRollbackOnly();
        });

        assertEquals(
                0L,
                jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM booking_event_cancellation_recipient
                        WHERE cancellation_id = ?
                        """, Long.class, cancellationId)
        );
    }

    @Test
    void preservesRecipientsAfterBookingCancellation() {

        register();

        UUID first = createBooking("CONFIRMED");
        UUID second = createBooking("CONFIRMED");

        assertTrue(retain(first));
        assertTrue(retain(second));

        jdbc.update("""
                UPDATE booking
                SET status = 'CANCELLED'
                WHERE event_id = ?
                """, eventId);

        // Simulate successful completion of the future Saga.
        jdbc.update("""
                UPDATE booking_event_cancellation
                SET status = 'COMPLETED',
                    completed_at = ?
                WHERE cancellation_id = ?
                """, Timestamp.from(now), cancellationId);

        var page0 = repository.recipients(
                eventId, cancellationId, 0, 1
        );

        var page1 = repository.recipients(
                eventId, cancellationId, 1, 1
        );

        assertEquals(2L, page0.totalElements());
        assertEquals(2L, page0.totalPages());

        assertEquals(1, page0.content().size());
        assertEquals(1, page1.content().size());

        assertNotEquals(
                page0.content().getFirst().bookingId(),
                page1.content().getFirst().bookingId()
        );

        assertEquals(
                page0,
                repository.recipients(
                        eventId, cancellationId, 0, 1
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> retain(first)
        );
    }

    @Test
    void refusesRecipientAccessBeforeCompletion() {

        register();

        var controller =
                new EventCancellationInternalController(repository);

        assertEquals(
                409,
                controller.recipients(
                        eventId, cancellationId, 0, 50
                ).getStatusCode().value()
        );

        assertEquals(
                404,
                controller.recipients(
                        UUID.randomUUID(), cancellationId, 0, 50
                ).getStatusCode().value()
        );

        assertEquals(
                400,
                controller.recipients(
                        eventId, cancellationId, 0, 51
                ).getStatusCode().value()
        );
    }

    @Test
    void rejectsConflictingCancellationIdentity() {

        register();

        assertThrows(
                IllegalStateException.class,
                () -> tx.execute(status ->
                        repository.register(
                                cancellationId,
                                eventId,
                                "different-correlation",
                                now
                        )
                )
        );
    }
}