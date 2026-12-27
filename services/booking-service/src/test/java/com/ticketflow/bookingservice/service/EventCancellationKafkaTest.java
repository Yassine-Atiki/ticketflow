package com.ticketflow.bookingservice.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.annotation.DirtiesContext;

import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude=",
                "booking.event-cancellation.enabled=true",
                "booking.payment-listener.enabled=false",
                "booking.confirmation-publisher.enabled=true",
                "booking.release-retry.enabled=false",
                "booking.event-cancellation.delay=PT1H",
                "booking.event-cancellation.publisher-delay=PT1H",
                "booking.confirmation-publisher.delay=PT1H",
                "booking.kafka.payment-retry.backoff-ms=100",
                "booking.kafka.payment-retry.max-attempts=2",
                "spring.kafka.listener.ack-mode=record",
                "spring.kafka.consumer.enable-auto-commit=false",
                "spring.kafka.consumer.auto-offset-reset=earliest",
                "spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                "spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
                "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
                "spring.kafka.producer.acks=all"
        }
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventCancellationKafkaTest {

    private static final String REQUESTED =
            "event.cancellation.requested.saga-test";

    private static final String DLT =
            "event.cancellation.requested.saga-test-dlt";

    private static final String COMPLETED =
            "booking.event-cancellation.completed.saga-test";

    private static final String CANCELLED =
            "booking.cancelled.saga-test";

    private static final String REFUND =
            "payment.refund.requested.saga-test";

    private static final String PAYMENT_DLT =
            "payment.succeeded.saga-test-dlt";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    private static final EmbeddedKafkaBroker BROKER =
            new EmbeddedKafkaKraftBroker(1, 1);

    @DynamicPropertySource
    static void configureInfrastructure(DynamicPropertyRegistry registry) {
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

        BROKER.afterPropertiesSet();

        BROKER.addTopics(
                REQUESTED,
                DLT,
                COMPLETED,
                CANCELLED,
                REFUND,
                PAYMENT_DLT,
                "booking.confirmed.saga-test",
                "booking.created.saga-test",
                "booking.expired.saga-test"
        );

        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");

        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");

        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");

        registry.add("spring.kafka.bootstrap-servers",
                BROKER::getBrokersAsString);

        registry.add("booking.event-cancellation.requested-topic",
                () -> REQUESTED);

        registry.add("booking.event-cancellation.requested-dlt",
                () -> DLT);

        registry.add("booking.event-cancellation.completed-topic",
                () -> COMPLETED);

        registry.add("booking.event-cancellation.group-id",
                () -> "booking-cancellation-saga-test");

        registry.add("booking.kafka.topics.booking-cancelled",
                () -> CANCELLED);

        registry.add("booking.kafka.topics.payment-refund-requested",
                () -> REFUND);

        registry.add("booking.kafka.topics.payment-succeeded-dlt",
                () -> PAYMENT_DLT);

        registry.add("booking.kafka.topics.booking-confirmed",
                () -> "booking.confirmed.saga-test");

        registry.add("booking.kafka.topics.booking-created",
                () -> "booking.created.saga-test");

        registry.add("booking.kafka.topics.booking-expired",
                () -> "booking.expired.saga-test");
    }

    @AfterAll
    static void stopInfrastructure() {
        try {
            BROKER.destroy();
        } finally {
            POSTGRES.stop();
        }
    }

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private BookingCapacity capacity;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private BookingConfirmationService confirmation;

    @Autowired
    private EventCancellationWorker worker;

    @Autowired
    private BookingExpirationService expiration;

    @Autowired
    private BookingConfirmedPublisher bookingPublisher;

    @Autowired
    private EventCancellationPublisher cancellationPublisher;

    @Autowired
    private PaymentCompensationPublisher paymentPublisher;

    private UUID seedBooking(UUID eventId) {
        UUID bookingId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO booking (
                    id, customer_id, event_id, status,
                    total_amount, currency, expires_at,
                    idempotency_key, created_at, updated_at
                )
                VALUES (
                    ?, ?, ?, 'PENDING_PAYMENT',
                    300.00, 'MAD',
                    CURRENT_TIMESTAMP + INTERVAL '10 minutes',
                    ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                )
                """,
                bookingId,
                UUID.randomUUID(),
                eventId,
                "saga-" + bookingId
        );

        jdbc.update("""
                INSERT INTO booking_line (
                    id, booking_id, ticket_tier_id,
                    quantity, unit_price_snapshot
                )
                VALUES (?, ?, ?, 2, 150.00)
                """,
                UUID.randomUUID(),
                bookingId,
                UUID.randomUUID()
        );

        return bookingId;
    }

    private String cancellationMessage(
            UUID eventId,
            UUID cancellationId,
            String correlationId
    ) {
        return objectMapper.writeValueAsString(Map.of(
                "eventId", UUID.randomUUID(),
                "eventType", "EventCancellationRequested",
                "schemaVersion", 1,
                "occurredAt", Instant.now().toString(),
                "aggregateId", eventId,
                "correlationId", correlationId,
                "payload", Map.of(
                        "cancellationId", cancellationId,
                        "eventId", eventId
                )
        ));
    }

    private void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime()
                + Duration.ofSeconds(20).toNanos();

        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }

            Thread.sleep(100);
        }

        fail("Expected condition was not reached");
    }

    private List<ConsumerRecord<String, String>> readRecords(
            String topic,
            int expected,
            Duration timeout
    ) {
        var properties = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                BROKER.getBrokersAsString(),

                ConsumerConfig.GROUP_ID_CONFIG,
                "saga-reader-" + UUID.randomUUID(),

                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",

                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,

                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,

                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class
        );

        var records =
                new ArrayList<ConsumerRecord<String, String>>();

        try (var consumer =
                     new KafkaConsumer<String, String>(properties)) {

            consumer.subscribe(List.of(topic));

            long deadline = System.nanoTime() + timeout.toNanos();

            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(
                        Duration.ofMillis(200)
                )) {
                    records.add(record);
                }

                if (records.size() >= expected) {
                    break;
                }
            }

            // Detect unexpected duplicate messages.
            for (var record : consumer.poll(Duration.ofSeconds(1))) {
                records.add(record);
            }
        }

        return records;
    }

    private String bookingStatus(UUID bookingId) {
        return jdbc.queryForObject("""
                SELECT status FROM booking WHERE id = ?
                """, String.class, bookingId);
    }

    @Test
    void completeCancellationSagaWithRealKafka() throws Exception {

        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        String correlation = UUID.randomUUID().toString();

        UUID confirmed = seedBooking(eventId);
        UUID pending = seedBooking(eventId);

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(
                        confirmed,
                        paymentId.toString(),
                        Instant.now(),
                        correlation
                )
        );

        String message = cancellationMessage(
                eventId, cancellationId, correlation
        );

        kafka.send(REQUESTED, eventId.toString(), message)
                .get(10, TimeUnit.SECONDS);

        await(() -> jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                """, Long.class, cancellationId) == 1L);

        // Invoke the real worker deterministically.
        worker.processPendingCancellations();

        assertEquals("CANCELLED", bookingStatus(confirmed));
        assertEquals("CANCELLED", bookingStatus(pending));

        // External Event capacity acknowledgement is mocked.
        expiration.releaseExpiredBooking(confirmed);
        expiration.releaseExpiredBooking(pending);

        worker.processPendingCancellations();

        assertEquals("COMPLETED", jdbc.queryForObject("""
                SELECT status
                FROM booking_event_cancellation
                WHERE cancellation_id = ?
                """, String.class, cancellationId));

        bookingPublisher.publishNextCancelled();
        bookingPublisher.publishNextCancelled();

        paymentPublisher.publishRefund();
        paymentPublisher.publishPendingPayment();

        cancellationPublisher.publishPending();

        // Replay the original event.
        kafka.send(REQUESTED, eventId.toString(), message)
                .get(10, TimeUnit.SECONDS);

        // Valid envelope with an incorrect Kafka key.
        String wrongKey = UUID.randomUUID().toString();

        kafka.send(REQUESTED, wrongKey, message)
                .get(10, TimeUnit.SECONDS);

        // Malformed JSON.
        kafka.send(REQUESTED, eventId.toString(), "{invalid-json")
                .get(10, TimeUnit.SECONDS);

        var deadLetters = readRecords(
                DLT, 2, Duration.ofSeconds(20)
        );

        assertEquals(2, deadLetters.size());

        assertTrue(deadLetters.stream().anyMatch(record ->
                wrongKey.equals(record.key())
                        && message.equals(record.value())
        ));

        assertTrue(deadLetters.stream().anyMatch(record ->
                "{invalid-json".equals(record.value())
        ));

        assertTrue(deadLetters.stream().allMatch(record ->
                record.headers().lastHeader(
                        "kafka_dlt-original-topic"
                ) != null
        ));

        worker.processPendingCancellations();

        bookingPublisher.publishNextCancelled();
        paymentPublisher.publishRefund();
        paymentPublisher.publishPendingPayment();
        cancellationPublisher.publishPending();

        var notices = readRecords(
                CANCELLED, 2, Duration.ofSeconds(20)
        );

        assertEquals(2, notices.size());

        assertTrue(notices.stream().anyMatch(record ->
                confirmed.toString().equals(record.key())
        ));

        assertTrue(notices.stream().anyMatch(record ->
                pending.toString().equals(record.key())
        ));

        for (var record : notices) {
            var json = objectMapper.readTree(record.value());

            assertEquals("BookingCancelled",
                    json.path("eventType").asText());

            assertEquals(cancellationId.toString(),
                    json.path("payload")
                            .path("cancellationId").asText());
        }

        var refunds = readRecords(
                REFUND, 2, Duration.ofSeconds(20)
        );

        assertEquals(2, refunds.size());

        for (var record : refunds) {
            var json = objectMapper.readTree(record.value());
            var payload = json.path("payload");

            assertEquals("PaymentRefundRequested",
                    json.path("eventType").asText());

            assertEquals(cancellationId.toString(),
                    payload.path("cancellationId").asText());

            assertEquals(record.key(),
                    payload.path("bookingId").asText());

            assertEquals(record.key(),
                    json.path("aggregateId").asText());

            assertEquals(json.path("eventId").asText(),
                    payload.path("requestId").asText());

            if (confirmed.toString().equals(record.key())) {
                assertEquals(paymentId.toString(),
                        payload.path("paymentId").asText());
            } else {
                assertEquals(pending.toString(), record.key());
                assertFalse(payload.has("paymentId"));
            }
        }

        var completed = readRecords(
                COMPLETED, 1, Duration.ofSeconds(20)
        );

        assertEquals(1, completed.size());

        var completion = objectMapper.readTree(
                completed.getFirst().value()
        );

        assertEquals(eventId.toString(),
                completed.getFirst().key());

        assertEquals("BookingEventCancellationCompleted",
                completion.path("eventType").asText());

        assertEquals(correlation,
                completion.path("correlationId").asText());

        assertEquals(cancellationId.toString(),
                completion.path("payload")
                        .path("cancellationId").asText());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_recipient
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, Long.class, cancellationId, confirmed));

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_recipient
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, Long.class, cancellationId, pending));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_outbox
                WHERE cancellation_id = ?
                  AND published_at IS NOT NULL
                """, Long.class, cancellationId));

        assertTrue(readRecords(
                PAYMENT_DLT, 1, Duration.ofSeconds(3)
        ).isEmpty());
    }
}