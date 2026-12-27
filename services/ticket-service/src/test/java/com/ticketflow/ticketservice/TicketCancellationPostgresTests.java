package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.event.BookingCancelledEvent;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import com.ticketflow.ticketservice.service.BookingCancelledService;
import com.ticketflow.ticketservice.service.TicketCheckInService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@EnabledIfEnvironmentVariable(named = "TICKET_POSTGRES_IT", matches = "true")
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=",
        "spring.flyway.enabled=true",
        "spring.flyway.placeholders.ticket_runtime_role=ticket_test",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Import(TicketCancellationPostgresTests.PostgresConfig.class)
class TicketCancellationPostgresTests {
    @Autowired
    private BookingCancelledService cancellation;

    @Autowired
    private TicketCheckInService checkIn;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @MockitoBean
    private ControlCodeCipher cipher;

    @Test
    void checkInWaitsForCancellationAndRejectsTheCancelledTicket() throws Exception {
        var ticket = issuedTicket();

        compete(() -> cancellation.handle(cancelEvent(ticket.bookingId())), () ->
                assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                        () -> checkIn.checkIn(ticket.code(), "operator", UUID.randomUUID())).getStatusCode()));

        assertEquals("CANCELLED", status(ticket));
        assertEquals(0, auditCount(ticket));
        assertTrue(cancellationRecorded(ticket));
    }

    @Test
    void cancellationWaitsForCheckInAndPreservesItsStatusAndAudit() throws Exception {
        var ticket = issuedTicket();

        compete(() -> assertEquals(TicketStatus.USED,
                        checkIn.checkIn(ticket.code(), "operator", UUID.randomUUID()).status()),
                () -> cancellation.handle(cancelEvent(ticket.bookingId())));

        assertEquals("USED", status(ticket));
        assertEquals(1, auditCount(ticket));
        assertTrue(cancellationRecorded(ticket));
    }

    private void compete(Runnable firstAction, Runnable secondAction) throws Exception {
        var firstHasLock = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> transactions.executeWithoutResult(transaction -> {
                firstAction.run();
                firstHasLock.countDown();
                try {
                    assertTrue(allowCommit.await(20, TimeUnit.SECONDS), "First transaction was not released");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }));
            try {
                assertTrue(firstHasLock.await(10, TimeUnit.SECONDS), "First transaction did not acquire the lock");
                var second = workers.submit(secondAction);
                waitForPostgresLock();
                allowCommit.countDown();
                first.get(10, TimeUnit.SECONDS);
                second.get(10, TimeUnit.SECONDS);
            } finally {
                allowCommit.countDown();
            }
        }
    }

    private void waitForPostgresLock() throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            var waiting = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock'
                          AND cardinality(pg_blocking_pids(pid)) > 0
                    )
                    """, Boolean.class);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            Thread.sleep(50);
        }
        fail("The second transaction never waited for a PostgreSQL lock");
    }

    private TestTicket issuedTicket() {
        var ticket = new TestTicket(UUID.randomUUID(), UUID.randomUUID(), "test_" + UUID.randomUUID());
        jdbc.update("""
                INSERT INTO tickets (id, booking_id, booking_line_id, unit_index, owner_subject,
                    status, issued_at, version, control_code_fingerprint)
                VALUES (?, ?, ?, 1, 'customer', 'ISSUED', CURRENT_TIMESTAMP, 0, ?)
                """, ticket.id(), ticket.bookingId(), UUID.randomUUID(), ControlCodeFingerprint.of(ticket.code()));
        return ticket;
    }

    private BookingCancelledEvent cancelEvent(UUID bookingId) {
        return new BookingCancelledEvent(UUID.randomUUID(), "BookingCancelled", 1, Instant.now(), bookingId,
                new BookingCancelledEvent.Payload(bookingId, "CANCELLED"));
    }

    private String status(TestTicket ticket) {
        return jdbc.queryForObject("SELECT status FROM tickets WHERE id = ?", String.class, ticket.id());
    }

    private int auditCount(TestTicket ticket) {
        return jdbc.queryForObject("SELECT count(*) FROM ticket_check_in_audit WHERE ticket_id = ?", Integer.class,
                ticket.id());
    }

    private boolean cancellationRecorded(TestTicket ticket) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM ticket_booking_state WHERE booking_id = ? AND cancelled_at IS NOT NULL
                )
                """, Boolean.class, ticket.bookingId()));
    }

    private record TestTicket(UUID id, UUID bookingId, String code) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresConfig {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:17").withUsername("ticket_test")
                    .withPassword(UUID.randomUUID().toString());
        }
    }
}
