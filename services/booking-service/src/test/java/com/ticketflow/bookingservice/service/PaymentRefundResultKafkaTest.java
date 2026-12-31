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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude=",
                "booking.event-cancellation.enabled=false",
                "booking.payment-listener.enabled=false",
                "booking.confirmation-publisher.enabled=false",
                "booking.release-retry.enabled=false",
                "booking.late-payment-refund.enabled=false",
                "booking.refund-result.enabled=true",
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
class PaymentRefundResultKafkaTest {

    private static final String REQUESTED =
            "payment.refund.requested.integration-test";

    private static final String REFUNDED =
            "payment.refunded.integration-test";

    private static final String FAILED =
            "payment.refund.failed.integration-test";

    private static final String REFUNDED_DLT =
            REFUNDED + "-dlt";

    private static final String FAILED_DLT =
            FAILED + "-dlt";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    private static final EmbeddedKafkaBroker BROKER =
            new EmbeddedKafkaKraftBroker(1, 1);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {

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
                REFUNDED,
                FAILED,
                REFUNDED_DLT,
                FAILED_DLT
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

        registry.add("booking.kafka.topics.payment-refund-requested",
                () -> REQUESTED);

        registry.add("booking.kafka.topics.payment-refunded",
                () -> REFUNDED);

        registry.add("booking.kafka.topics.payment-refund-failed",
                () -> FAILED);

        registry.add("booking.kafka.topics.payment-refunded-dlt",
                () -> REFUNDED_DLT);

        registry.add("booking.kafka.topics.payment-refund-failed-dlt",
                () -> FAILED_DLT);

        registry.add("booking.kafka.refund-result-group-id",
                () -> "booking-refund-integration-test");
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
    private PlatformTransactionManager transactionManager;

    private record Fixture(
            UUID bookingId,
            UUID paymentId,
            UUID requestId,
            String correlationId
    ) {}

    private Fixture seedLatePayment() {

        UUID bookingId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        String correlationId = UUID.randomUUID().toString();

        jdbc.update("""
                INSERT INTO booking (
                    id, customer_id, event_id, status,
                    total_amount, currency, expires_at,
                    idempotency_key, created_at, updated_at
                )
                VALUES (
                    ?, ?, ?, 'EXPIRED',
                    300.00, 'MAD',
                    CURRENT_TIMESTAMP - INTERVAL '10 minutes',
                    ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                )
                """,
                bookingId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "refund-" + bookingId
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

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        Instant.now(),
                        correlationId
                )
        );

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_late_payment_refund
                WHERE booking_id = ?
                  AND payment_id = ?
                """, UUID.class, bookingId, paymentId);

        assertNotNull(requestId);

        return new Fixture(
                bookingId, paymentId, requestId, correlationId
        );
    }

    private String resultMessage(Fixture fixture, boolean failed) {

        var payload = new java.util.HashMap<String, Object>();

        payload.put("requestId", fixture.requestId());
        payload.put("bookingId", fixture.bookingId());
        payload.put("paymentId", fixture.paymentId());

        if (failed) {
            payload.put("failureCode", "REFUND_FAILED");
        }

        return objectMapper.writeValueAsString(Map.of(
                "eventId", UUID.randomUUID(),
                "eventType", failed
                        ? "PaymentRefundFailed"
                        : "PaymentRefunded",
                "schemaVersion", 1,
                "occurredAt", Instant.now().toString(),
                "aggregateId", fixture.bookingId(),
                "correlationId", fixture.correlationId(),
                "payload", payload
        ));
    }

    private void await(BooleanSupplier condition) throws Exception {

        long deadline = System.nanoTime()
                + Duration.ofSeconds(25).toNanos();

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
            int expected
    ) {

        var properties = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                BROKER.getBrokersAsString(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "refund-reader-" + UUID.randomUUID(),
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

            long deadline = System.nanoTime()
                    + Duration.ofSeconds(25).toNanos();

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

            for (var record : consumer.poll(Duration.ofSeconds(1))) {
                records.add(record);
            }
        }

        return records;
    }

    private Long resultCount(Fixture fixture) {

        return jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, Long.class, fixture.requestId());
    }

    @Test
    void refundRequestsAndResultsWorkWithRealKafkaWithoutCollectiveSaga()
            throws Exception {

        Fixture success = seedLatePayment();
        Fixture failure = seedLatePayment();

        // Manual execution keeps the test deterministic.
        // Kafka publication and PostgreSQL are real.
        var publisher = new LatePaymentRefundPublisher(
                jdbc, kafka, objectMapper, REQUESTED
        );

        var transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status ->
                publisher.publishNext());

        transaction.executeWithoutResult(status ->
                publisher.publishNext());

        transaction.executeWithoutResult(status ->
                publisher.publishNext());

        var requests = readRecords(REQUESTED, 2);

        assertEquals(2, requests.size());

        for (var record : requests) {

            Fixture expected =
                    record.key().equals(success.bookingId().toString())
                            ? success : failure;

            assertEquals(expected.bookingId().toString(), record.key());

            var message = objectMapper.readTree(record.value());

            assertEquals("PaymentRefundRequested",
                    message.path("eventType").asText());

            assertEquals(expected.requestId().toString(),
                    message.path("eventId").asText());

            assertEquals(expected.correlationId(),
                    message.path("correlationId").asText());

            var payload = message.path("payload");

            assertEquals(expected.requestId().toString(),
                    payload.path("requestId").asText());

            assertEquals(expected.paymentId().toString(),
                    payload.path("paymentId").asText());

            assertEquals("LATE_PAYMENT",
                    payload.path("reason").asText());

            assertFalse(payload.has("cancellationId"));
        }

        assertEquals(2L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_late_payment_refund
                WHERE published_at IS NOT NULL
                """, Long.class));

        String successMessage = resultMessage(success, false);
        String failureMessage = resultMessage(failure, true);

        // Simulate Payment responses and Kafka replays.
        for (int replay = 0; replay < 2; replay++) {

            kafka.send(
                    REFUNDED,
                    success.bookingId().toString(),
                    successMessage
            ).get(10, TimeUnit.SECONDS);

            kafka.send(
                    FAILED,
                    failure.bookingId().toString(),
                    failureMessage
            ).get(10, TimeUnit.SECONDS);
        }

        await(() -> resultCount(success) == 1L
                && resultCount(failure) == 1L);

        // Invalid Kafka keys must reach their respective DLT.
        String wrongKey = UUID.randomUUID().toString();

        kafka.send(REFUNDED, wrongKey, successMessage)
                .get(10, TimeUnit.SECONDS);

        kafka.send(FAILED, wrongKey, failureMessage)
                .get(10, TimeUnit.SECONDS);

        var successDlt = readRecords(REFUNDED_DLT, 1);
        var failureDlt = readRecords(FAILED_DLT, 1);

        assertEquals(1, successDlt.size());
        assertEquals(1, failureDlt.size());

        assertEquals(wrongKey, successDlt.getFirst().key());
        assertEquals(wrongKey, failureDlt.getFirst().key());

        assertEquals(successMessage, successDlt.getFirst().value());
        assertEquals(failureMessage, failureDlt.getFirst().value());

        assertEquals(1L, resultCount(success));
        assertEquals(1L, resultCount(failure));

        assertEquals("REFUNDED", jdbc.queryForObject("""
                SELECT status
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, success.requestId()));

        assertEquals("FAILED", jdbc.queryForObject("""
                SELECT status
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, failure.requestId()));

        assertEquals("REFUND_FAILED", jdbc.queryForObject("""
                SELECT failure_code
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, failure.requestId()));

        assertEquals(success.correlationId(), jdbc.queryForObject("""
                SELECT correlation_id
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, success.requestId()));

        assertEquals(2L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking
                WHERE id IN (?, ?)
                  AND status = 'EXPIRED'
                """, Long.class,
                success.bookingId(), failure.bookingId()));

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE event_type = 'BookingConfirmed'
                  AND booking_id IN (?, ?)
                """, Long.class,
                success.bookingId(), failure.bookingId()));
    }
}