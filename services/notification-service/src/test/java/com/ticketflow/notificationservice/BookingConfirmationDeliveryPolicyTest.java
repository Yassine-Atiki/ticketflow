package com.ticketflow.notificationservice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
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

/**
 * Delivery outcomes driven by the Customer Service integration, replayed against the real
 * request table: a 404 (unknown recipient) is terminal and skips the request, while temporary
 * lookup failures and incomplete responses stay bounded by the existing retry policy.
 */
class BookingConfirmationDeliveryPolicyTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BOOKING_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private NotificationRequestRepository repository;

    @BeforeEach
    void createDatabase() {
        database = new EmbeddedDatabaseBuilder()
            .setType(EmbeddedDatabaseType.H2)
            .setName("delivery-policy-" + UUID.randomUUID() + ";MODE=PostgreSQL")
            .addScript("db/migration/V1__create_notification_request.sql")
            .addScript("db/migration/V2__add_notification_delivery_attempts.sql")
            .addScript("db/migration/V3__add_delivery_start_timestamp.sql")
            .addScript("db/migration/V8__add_reminder_planning.sql")
            .build();
        jdbc = new JdbcTemplate(database);
        repository = new NotificationRequestRepository(jdbc);
        jdbc.update("""
                INSERT INTO notification_request (event_id, booking_id, customer_id, channel, status)
                VALUES (?, ?, ?, 'EMAIL', 'PENDING')
                """, EVENT_ID, BOOKING_ID, CUSTOMER_ID);
    }

    @AfterEach
    void closeDatabase() {
        database.shutdown();
    }

    @Test
    void marksTheRequestSkippedOnceWhenTheRecipientIsDefinitivelyUnknown() {
        var sent = new ArrayList<UUID>();
        deliverAt(0, id -> Optional.empty(), sent);
        assertThat(requestStatus()).isEqualTo("SKIPPED");
        assertThat(sent).isEmpty();
        // SKIPPED is terminal: replaying the delivery does not touch the row again.
        deliverAt(1, id -> Optional.empty(), sent);
        assertThat(sent).isEmpty();
        assertThat(attemptCount()).isEqualTo(1);
        assertThat(requestStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void keepsTheRequestPendingAndBoundsAttemptsWhenTheRecipientLookupFailsTemporarily() {
        var sent = new ArrayList<UUID>();
        BookingConfirmationEmailPreparer.RecipientLookup unavailable = id -> {
            assertThat(id).isEqualTo(CUSTOMER_ID);
            throw new IllegalStateException("Customer recipient lookup failed");
        };
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(deliverAt(attempt, unavailable, sent))
                    .hasMessage("Customer recipient lookup failed");
        }
        // The exhausted request is terminal: the worker no longer touches the row.
        assertThat(deliverAt(3, unavailable, sent)).isNull();
        assertThat(sent).isEmpty();
        assertThat(requestStatus()).isEqualTo("FAILED");
        assertThat(attemptCount()).isEqualTo(3);
    }

    @Test
    void keepsTheRequestPendingWhenTheRecipientResponseIsIncomplete() {
        var sent = new ArrayList<UUID>();
        assertThat(deliverAt(0, id -> Optional.of(
                new BookingConfirmationEmailPreparer.Recipient(" ", true, NotificationChannel.EMAIL)), sent))
                .hasMessageContaining("indisponible");
        assertThat(deliverAt(1, id -> {
            throw new IllegalStateException("Customer recipient response is incomplete");
        }, sent)).hasMessage("Customer recipient response is incomplete");
        assertThat(sent).isEmpty();
        assertThat(requestStatus()).isEqualTo("PENDING");
        assertThat(attemptCount()).isEqualTo(2);
    }

    private RuntimeException deliverAt(int attemptIndex,
                                      BookingConfirmationEmailPreparer.RecipientLookup lookup,
                                      List<UUID> sent) {
        var now = Instant.now().plusSeconds(5).plusSeconds(attemptIndex * 31L);
        var delivery = new BookingConfirmationDelivery(repository,
                new BookingConfirmationEmailPreparer(lookup),
                (id, email) -> sent.add(id),
                new DataSourceTransactionManager(database),
                Clock.fixed(now, ZoneOffset.UTC), Duration.ZERO, 3);
        try {
            delivery.deliver(EVENT_ID);
        } catch (RuntimeException failure) {
            return failure;
        }
        return null;
    }

    private String requestStatus() {
        return jdbc.queryForObject("SELECT status FROM notification_request WHERE event_id = ?", String.class, EVENT_ID);
    }

    private int attemptCount() {
        return jdbc.queryForObject("SELECT attempt_count FROM notification_request WHERE event_id = ?", Integer.class, EVENT_ID);
    }
}
