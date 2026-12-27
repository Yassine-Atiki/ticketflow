package com.ticketflow.notificationservice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.Optional;
import java.util.ArrayList;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class BookingConfirmedListenerTest {

    private static final UUID EVENT_ID = UUID.fromString("9c20e4d8-bbe8-457b-8c82-b8edddbcdbea");
    private static final UUID BOOKING_ID = UUID.fromString("fcb0b276-91a4-4bac-8c56-27a72ef07a06");
    private static final UUID CUSTOMER_ID = UUID.fromString("0d70225a-40c8-4136-9d25-49a552529a30");
    private static final String MESSAGE = """
            {
              "eventId": "%s",
              "eventType": "BookingConfirmed",
              "schemaVersion": 1,
              "occurredAt": "2026-12-08T20:00:00Z",
              "aggregateId": "%s",
              "payload": {
                "bookingId": "%s",
                "customerId": "%s",
                "totalAmount": 120.00,
                "currency": "MAD",
                "lines": []
              }
            }
            """.formatted(EVENT_ID, BOOKING_ID, BOOKING_ID, CUSTOMER_ID);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private BookingConfirmedListener listener;

    @BeforeEach
    void createDatabase() {
       database = new EmbeddedDatabaseBuilder()
        .setType(EmbeddedDatabaseType.H2)
        .setName("notification-" + UUID.randomUUID() + ";MODE=PostgreSQL")
        .addScript("db/migration/V1__create_notification_request.sql")
        .addScript("db/migration/V2__add_notification_delivery_attempts.sql")
        .addScript("db/migration/V3__add_delivery_start_timestamp.sql")
        .addScript("db/migration/V8__add_reminder_planning.sql")
        .build();
        jdbc = new JdbcTemplate(database);
        listener = new BookingConfirmedListener(mapper, new NotificationRequestRepository(jdbc));
    }

    @AfterEach
    void closeDatabase() {
        database.shutdown();
    }

    @Test
    void readsTheBookingEventAndItsIdentifiers() {
        var event = mapper.readValue(MESSAGE, BookingConfirmedEvent.class);

        assertThat(event.eventId()).isEqualTo(EVENT_ID);
        assertThat(event.payload().bookingId()).isEqualTo(BOOKING_ID);
        assertThat(event.payload().customerId()).isEqualTo(CUSTOMER_ID);
    }

    @Test
    void recordsOnePendingEmailWhenTheEventIsReplayed(CapturedOutput output) {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());

        assertThat(output.getAll()).contains("eventId=" + EVENT_ID).doesNotContain(CUSTOMER_ID.toString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_request", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT * FROM notification_request WHERE event_id = ?", EVENT_ID))
                .containsEntry("BOOKING_ID", BOOKING_ID)
                .containsEntry("CUSTOMER_ID", CUSTOMER_ID)
                .containsEntry("CHANNEL", "EMAIL")
                .containsEntry("STATUS", "PENDING");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "{", "null", "{}"})
    void rejectsUnreadableOrIncompleteMessages(String message) {
        assertThatThrownBy(() ->
                listener.onBookingConfirmed(message, BOOKING_ID.toString())
        ).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_request", Integer.class)).isZero();
    }

    @Test
    void rejectsUnsupportedVersionAndInconsistentBookingId() {
        var payload = new BookingConfirmedEvent.Payload(BOOKING_ID, CUSTOMER_ID);

        assertThatThrownBy(() -> new BookingConfirmedEvent(EVENT_ID, "BookingConfirmed", 2, BOOKING_ID, payload))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BookingConfirmedEvent(EVENT_ID, "BookingConfirmed", 1, CUSTOMER_ID, payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sendsAndMarksTheRequestOnlyOnce() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var sent = new ArrayList<UUID>();
        var delivery = delivery(true, (id, email) -> {
            assertThat(email.to()).isEqualTo("client@example.test");
            sent.add(id);
        });

        delivery.deliver(EVENT_ID);
        delivery.deliver(EVENT_ID);

        assertThat(sent).containsExactly(EVENT_ID);
        assertThat(requestStatus()).isEqualTo("SENT");
    }

    @Test
    void skipsTheRequestWhenConfirmationsAreDisabled() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        delivery(false, (id, email) -> {
            throw new AssertionError("No email expected");
        }).deliver(EVENT_ID);

        assertThat(requestStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void keepsTheRequestPendingAfterAnEmailSenderFailure() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var delivery = delivery(true, (id, email) -> {
            throw new IllegalStateException("Sender unavailable");
        });

        assertThatThrownBy(() -> delivery.deliver(EVENT_ID)).hasMessage("Sender unavailable");
        assertThat(requestStatus()).isEqualTo("PENDING");
    }

    @Test
    void retriesThePendingRequestWithTheSameEventIdAfterSenderRecovery() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var attempts = new ArrayList<UUID>();
        var delivery = delivery(true, (id, email) -> {
            attempts.add(id);
            if (attempts.size() == 1) {
                throw new IllegalStateException("Sender unavailable");
            }
        });

        assertThatThrownBy(() -> delivery.deliver(EVENT_ID)).hasMessage("Sender unavailable");
        assertThat(requestStatus()).isEqualTo("PENDING");

        delivery.deliver(EVENT_ID);
        delivery.deliver(EVENT_ID);

        assertThat(attempts).containsExactly(EVENT_ID, EVENT_ID);
        assertThat(requestStatus()).isEqualTo("SENT");
    }

    @Test
    void marksTheRequestSkippedWhenCustomerServiceReportsAnUnknownRecipient() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var delivery = new BookingConfirmationDelivery(
                new NotificationRequestRepository(jdbc),
                new BookingConfirmationEmailPreparer(id -> Optional.empty()),
                (id, email) -> { throw new AssertionError("No email expected"); },
                new DataSourceTransactionManager(database)
        );
        delivery.deliver(EVENT_ID);
        assertThat(requestStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void preservesDeliveryStartAfterAnInterruptedTransactionAndBlocksExpiredRetries() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var delivery = delivery(true, (id, email) -> {
            attempts.incrementAndGet();
            throw new AssertionError("Simulated process interruption after send");
        });
        assertThatThrownBy(() -> delivery.deliver(EVENT_ID)).isInstanceOf(AssertionError.class);
        assertThat(requestStatus()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT first_delivery_started_at FROM notification_request WHERE event_id = ?", java.sql.Timestamp.class, EVENT_ID)).isNotNull();
        jdbc.update("UPDATE notification_request SET first_delivery_started_at = ? WHERE event_id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minus(Duration.ofHours(24))), EVENT_ID);
        assertThatThrownBy(() -> delivery.deliver(EVENT_ID)).hasMessageContaining("manual review required");
        assertThat(requestStatus()).isEqualTo("REVIEW_REQUIRED");
        assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    void workerProcessesPendingRequestsWithoutSendingDuplicates() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var sent = new ArrayList<UUID>();
        var worker = new BookingConfirmationWorker(new NotificationRequestRepository(jdbc),
                delivery(true, (id, email) -> sent.add(id)), Clock.systemUTC());
        worker.processPending();
        worker.processPending();
        assertThat(sent).containsExactly(EVENT_ID);
        assertThat(requestStatus()).isEqualTo("SENT");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void simulatesCustomerAndEmailProviderForTheCompleteConfirmationFlow(boolean enabled) {
        var simulatedCustomers = Map.of(CUSTOMER_ID,
                new BookingConfirmationEmailPreparer.Recipient("client@example.test", enabled, NotificationChannel.EMAIL));
        var preparer = new BookingConfirmationEmailPreparer(id -> Optional.ofNullable(simulatedCustomers.get(id)));
        var builder = org.springframework.web.client.RestClient.builder().baseUrl("https://api.resend.com");
        var provider = org.springframework.test.web.client.MockRestServiceServer.bindTo(builder).build();
        if (enabled) {
            provider.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("https://api.resend.com/emails"))
                    .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("Idempotency-Key", "booking-confirmed/" + EVENT_ID))
                    .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.to[0]").value("client@example.test"))
                    .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.text").value(org.hamcrest.Matchers.containsString(BOOKING_ID.toString())))
                    .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                            "{\"id\":\"simulated-acceptance\"}", org.springframework.http.MediaType.APPLICATION_JSON));
        }
        var repository = new NotificationRequestRepository(jdbc);
        var delivery = new BookingConfirmationDelivery(repository, preparer,
                new ResendEmailSender(builder.build(), "test-key", "ticketflow@example.test"),
                new DataSourceTransactionManager(database));
        var worker = new BookingConfirmationWorker(repository, delivery, Clock.systemUTC());
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        worker.processPending();
        worker.processPending();
        provider.verify();
        assertThat(requestStatus()).isEqualTo(enabled ? "SENT" : "SKIPPED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_request", Integer.class)).isEqualTo(1);
    }

    @Test
    void concurrentDeliveriesSendTheSameRequestOnlyOnce() throws Exception {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var sends = new java.util.concurrent.atomic.AtomicInteger();
        var firstSending = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var first = delivery(true, (id, email) -> {
            sends.incrementAndGet();
            firstSending.countDown();
            try {
                if (!releaseFirst.await(5, TimeUnit.SECONDS)) throw new AssertionError("First send timed out");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
        });
        var second = delivery(true, (id, email) -> sends.incrementAndGet());
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var firstResult = executor.submit(() -> first.deliver(EVENT_ID));
            assertThat(firstSending.await(5, TimeUnit.SECONDS)).isTrue();
            var secondResult = executor.submit(() -> {
                secondStarted.countDown();
                second.deliver(EVENT_ID);
            });
            assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // The first transaction still holds the row lock while the second starts.
            releaseFirst.countDown();
            firstResult.get(5, TimeUnit.SECONDS);
            secondResult.get(5, TimeUnit.SECONDS);
            assertThat(sends.get()).isEqualTo(1);
            assertThat(requestStatus()).isEqualTo("SENT");
            assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_request WHERE event_id = ?", Integer.class, EVENT_ID)).isEqualTo(1);
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void workerStopsAfterThreeFailedAttempts() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());

        var attempts = new ArrayList<UUID>();
        var repository = new NotificationRequestRepository(jdbc);
        var now = java.time.Instant.now().plusSeconds(5)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

        var preparer = new BookingConfirmationEmailPreparer(id ->
                Optional.of(new BookingConfirmationEmailPreparer.Recipient(
                        "client@example.test", true, NotificationChannel.EMAIL)));

        for (int i = 0; i < 4; i++) {
            var clock = Clock.fixed(
                    now.plusSeconds(i * 31L),
                    java.time.ZoneOffset.UTC);

            var delivery = new BookingConfirmationDelivery(
                    repository,
                    preparer,
                    (id, email) -> {
                        attempts.add(id);
                        throw new IllegalStateException("Sender unavailable");
                    },
                    new DataSourceTransactionManager(database),
                    clock,
                    Duration.ofSeconds(30),
                    3
            );

            new BookingConfirmationWorker(
                    repository, delivery, clock
            ).processPending();
        }

        assertThat(attempts).containsExactly(
                EVENT_ID, EVENT_ID, EVENT_ID);

        assertThat(requestStatus()).isEqualTo("FAILED");

        assertThat(jdbc.queryForObject(
                "SELECT attempt_count FROM notification_request WHERE event_id = ?",
                Integer.class, EVENT_ID)).isEqualTo(3);
    }

    @Test
    void workerDoesNotRetryBeforeTheNextAttemptIsDue() {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var sent = new ArrayList<UUID>();
        var repository = new NotificationRequestRepository(jdbc);
        var preparer = new BookingConfirmationEmailPreparer(id -> Optional.of(
                new BookingConfirmationEmailPreparer.Recipient("client@example.test", true, NotificationChannel.EMAIL)));
        var delivery = new BookingConfirmationDelivery(repository, preparer, (id, email) -> {
            sent.add(id);
            throw new IllegalStateException("Sender unavailable");
        }, new DataSourceTransactionManager(database));
        var worker = new BookingConfirmationWorker(repository, delivery, Clock.systemUTC());
        worker.processPending();
        worker.processPending();
        assertThat(sent).containsExactly(EVENT_ID);
        assertThat(requestStatus()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_request WHERE event_id = ?", Integer.class, EVENT_ID)).isEqualTo(1);
    }

    @Test
    void scheduledDeliveryIsActivatedWithTestAdapters() throws InterruptedException {
        listener.onBookingConfirmed(MESSAGE, BOOKING_ID.toString());
        var sent = new CountDownLatch(1);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("delivery-test", Map.of(
                    "notification.delivery.enabled", "true", "notification.delivery.poll-delay-ms", "50")));
            context.registerBean(NotificationRequestRepository.class, () -> new NotificationRequestRepository(jdbc));
            context.registerBean(org.springframework.transaction.PlatformTransactionManager.class,
                    () -> new DataSourceTransactionManager(database));
            context.registerBean(BookingConfirmationEmailPreparer.RecipientLookup.class,
                    () -> id -> Optional.of(new BookingConfirmationEmailPreparer.Recipient("client@example.test", true, NotificationChannel.EMAIL)));
            context.registerBean(BookingConfirmationDelivery.EmailSender.class, () -> (id, email) -> {
                assertThat(id).isEqualTo(EVENT_ID);
                assertThat(email.to()).isEqualTo("client@example.test");
                sent.countDown();
            });
            context.register(NotificationDeliveryConfiguration.class);
            context.refresh();
            assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!"SENT".equals(requestStatus()) && System.nanoTime() < deadline) Thread.sleep(20);
            assertThat(requestStatus()).isEqualTo("SENT");
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "invalid-key",
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    })
    void rejectsMissingOrIncorrectKafkaKey(String key) {

        assertThatThrownBy(() ->
                listener.onBookingConfirmed(MESSAGE, key)
        ).isInstanceOf(IllegalArgumentException.class);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_request",
                Integer.class
        )).isZero();
    }

    private BookingConfirmationDelivery delivery(boolean enabled, BookingConfirmationDelivery.EmailSender sender) {
        var preparer = new BookingConfirmationEmailPreparer(id ->
                Optional.of(new BookingConfirmationEmailPreparer.Recipient("client@example.test", enabled, NotificationChannel.EMAIL)));
        return new BookingConfirmationDelivery(
                new NotificationRequestRepository(jdbc), preparer, sender, new DataSourceTransactionManager(database),
                Clock.systemUTC(), Duration.ZERO, 3
        );
    }

    private String requestStatus() {
        return jdbc.queryForObject("SELECT status FROM notification_request WHERE event_id = ?", String.class, EVENT_ID);
    }
}
