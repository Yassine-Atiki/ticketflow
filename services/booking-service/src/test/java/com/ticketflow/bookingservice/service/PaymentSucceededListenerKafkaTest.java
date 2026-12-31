package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.config.BookingKafkaErrorConfiguration;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Fiabilite du consommateur {@code payment.succeeded} sur un Kafka embarque isole
 * et une base PostgreSQL de test : reprise bornee, DLT, absence de perte,
 * retraitement controle du DLT et propagation du correlationId.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaymentSucceededListenerKafkaTest {

    private static final String DLT_ORIGINAL_TOPIC_HEADER = "kafka_dlt-original-topic";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    private static final EmbeddedKafkaBroker BROKER =
            new EmbeddedKafkaKraftBroker(1, 1);

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        POSTGRES.start();
        BROKER.afterPropertiesSet();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @AfterAll
    static void stopInfrastructures() {
        POSTGRES.stop();
    }

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BookingConfirmationService confirmation;

    private String bootstrap() {
        return BROKER.getBrokersAsString();
    }

    // ---------------------------------------------------------------
    // Infrastructure Kafka de test isolee
    // ---------------------------------------------------------------

    private static final class ProducerHandle implements AutoCloseable {
        private final DefaultKafkaProducerFactory<String, String> factory;
        private final KafkaTemplate<String, String> template;

        ProducerHandle(DefaultKafkaProducerFactory<String, String> factory,
                       KafkaTemplate<String, String> template) {
            this.factory = factory;
            this.template = template;
        }

        KafkaTemplate<String, String> template() {
            return template;
        }

        @Override
        public void close() {
            factory.destroy();
        }
    }

    private ProducerHandle producerHandle() {
        var factory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all"
        ));
        return new ProducerHandle(factory, new KafkaTemplate<>(factory));
    }

    private void createTopics(String... topics) {
        BROKER.addTopics(topics);
    }

    private Map<String, Object> consumerProps(String group) {
        return Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap(),
                ConsumerConfig.GROUP_ID_CONFIG, group,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class
        );
    }

    @SuppressWarnings("unchecked")
    private static KafkaOperations<Object, Object> operations(KafkaTemplate<String, String> template) {
        return (KafkaOperations<Object, Object>) (KafkaOperations<?, ?>) template;
    }

    private ConcurrentMessageListenerContainer<String, String> container(
            String topic,
            String group,
            CommonErrorHandler errorHandler,
            MessageListener<String, String> listener
    ) {
        var properties = new ContainerProperties(topic);
        properties.setAckMode(ContainerProperties.AckMode.RECORD);
        properties.setMessageListener(listener);

        var container = new ConcurrentMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<>(
                        consumerProps(group), new StringDeserializer(), new StringDeserializer()
                ), properties
        );
        container.setCommonErrorHandler(errorHandler);
        return container;
    }

    private MessageListener<String, String> recordingListener(
            PaymentSucceededListener listener, AtomicInteger deliveries
    ) {
        return record -> {
            deliveries.incrementAndGet();
            listener.onPaymentSucceeded(record.value());
        };
    }

    private Optional<ConsumerRecord<String, String>> readOne(
            String topic, String group, Duration timeout
    ) {
        try (var consumer = new KafkaConsumer<String, String>(consumerProps(group))) {
            consumer.subscribe(List.of(topic));
            var deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    return Optional.of(record);
                }
            }
        }
        return Optional.empty();
    }

    private void seedPendingBooking(UUID bookingId, String key) {
        jdbc.update("""
                INSERT INTO booking (id, customer_id, event_id, status, total_amount, currency,
                                     expires_at, idempotency_key, created_at, updated_at)
                VALUES (?, ?, ?, 'PENDING_PAYMENT', 300.00, 'MAD',
                        CURRENT_TIMESTAMP + INTERVAL '10 minutes', ?, CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP)
                """, bookingId, UUID.randomUUID(), UUID.randomUUID(), key);
        jdbc.update("""
                INSERT INTO booking_line (id, booking_id, ticket_tier_id, quantity, unit_price_snapshot)
                VALUES (?, ?, ?, 2, 150.00)
                """, UUID.randomUUID(), bookingId, UUID.randomUUID());
    }

    private String awaitConfirmedStatus(UUID bookingId) throws InterruptedException {
        String status = null;
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            status = jdbc.queryForObject(
                    "SELECT status FROM booking WHERE id = ?", String.class, bookingId
            );
            if ("CONFIRMED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private String paymentMessage(UUID eventId, UUID paymentId, UUID bookingId, String correlationId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "PaymentSucceeded",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "paymentId": "%s",
                  "bookingId": "%s",
                  "correlationId": "%s"
                }
                """.formatted(eventId, paymentId, bookingId, correlationId);
    }

    private String storedEnvelope(UUID bookingId) {
        return jdbc.queryForObject("""
                SELECT payload::text
                FROM booking_outbox
                WHERE booking_id = ? AND event_type = 'BookingConfirmed'
                """, String.class, bookingId);
    }

    private String storedCorrelation(UUID bookingId) {
        return jdbc.queryForObject("""
                SELECT correlation_id
                FROM booking_outbox
                WHERE booking_id = ? AND event_type = 'BookingConfirmed'
                """, String.class, bookingId);
    }

    // ---------------------------------------------------------------
    // Scenarios exiges
    // ---------------------------------------------------------------

    @Test
    void uneErreurTemporairePuisUnSuccesConfirmeSansDlt() throws Exception {
        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.retry." + suffix;
        var dlt = "payment.succeeded.retry." + suffix + "-dlt";
        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var correlation = suffix.toString();
        var listenerCalls = new AtomicInteger();
        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        createTopics(topic, dlt);
        seedPendingBooking(bookingId, "retry-" + suffix);

        var producerHandle = producerHandle();
        var producer = producerHandle.template();
        var failingFirst = new AtomicInteger();
        var container = container(
                topic,
                "booking-retry-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(operations(producer), 100, 2, dlt),
                record -> {
                    listenerCalls.incrementAndGet();
                    if (failingFirst.compareAndSet(0, 1)) {
                        throw new IllegalStateException("Indisponibilité temporaire de la base.");
                    }
                    listener.onPaymentSucceeded(record.value());
                }
        );

        try {
            producer.send(topic, bookingId.toString(),
                    paymentMessage(UUID.randomUUID(), paymentId, bookingId, correlation))
                    .get(10, TimeUnit.SECONDS);

            container.start();

            assertEquals("CONFIRMED", awaitConfirmedStatus(bookingId));
            assertTrue(listenerCalls.get() >= 2,
                    "L'erreur temporaire doit avoir été rejouée avant le succès.");
            assertTrue(readOne(dlt, "dlt-check-" + suffix, Duration.ofSeconds(5)).isEmpty(),
                    "Aucun message ne doit rejoindre le DLT après un succès.");

            var envelope = objectMapper.readTree(storedEnvelope(bookingId));
            assertEquals(correlation, envelope.path("correlationId").asString());
            assertEquals(correlation, storedCorrelation(bookingId));
        } finally {
            container.stop();
            producerHandle.close();
        }
    }

    @Test
    void epuiseLesTentativesEtPublieDansLeDltSansPerte() throws Exception {
        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.dlt." + suffix;
        var dlt = "payment.succeeded.dlt." + suffix + "-dlt";
        var bookingId = UUID.randomUUID();
        var listenerCalls = new AtomicInteger();
        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        createTopics(topic, dlt);
        // Aucune réservation : chaque traitement échoue et épuise les tentatives.

        var producerHandle = producerHandle();
        var producer = producerHandle.template();
        var container = container(
                topic,
                "booking-dlt-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(operations(producer), 50, 2, dlt),
                recordingListener(listener, listenerCalls)
        );

        try {
            producer.send(topic, bookingId.toString(),
                    paymentMessage(UUID.randomUUID(), UUID.randomUUID(), bookingId,
                            suffix.toString())).get(10, TimeUnit.SECONDS);

            container.start();

            var dead = readOne(dlt, "dlt-read-" + suffix, Duration.ofSeconds(20));
            assertTrue(dead.isPresent(), "Le message en échec définitif doit atteindre le DLT.");
            assertEquals(bookingId.toString(), dead.get().key());
            assertEquals(
                    suffix.toString(),
                    objectMapper.readTree(dead.get().value())
                            .path("correlationId").asString()
            );

            var originalTopic = new String(dead.get().headers()
                    .lastHeader(DLT_ORIGINAL_TOPIC_HEADER).value(), StandardCharsets.UTF_8);
            assertEquals(topic, originalTopic);

            assertEquals(3, listenerCalls.get(),
                    "Une tentative initiale et deux reprises, puis DLT.");
            assertEquals(0L, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM booking_outbox
                    WHERE booking_id = ? AND event_type = 'BookingConfirmed'
                    """, Long.class, bookingId).longValue());
        } finally {
            container.stop();
            producerHandle.close();
        }
    }

    @Test
    void unMessageInvalideAtteintLeDltSansReprise() throws Exception {
        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.invalid." + suffix;
        var dlt = "payment.succeeded.invalid." + suffix + "-dlt";
        var listenerCalls = new AtomicInteger();
        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        createTopics(topic, dlt);

        var invalid = "{\"eventId\":\"" + UUID.randomUUID() + "\"}";
        var producerHandle = producerHandle();
        var producer = producerHandle.template();
        var container = container(
                topic,
                "booking-invalid-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(operations(producer), 50, 2, dlt),
                recordingListener(listener, listenerCalls)
        );

        try {
            producer.send(topic, null, invalid).get(10, TimeUnit.SECONDS);

            container.start();

            var dead = readOne(dlt, "dlt-invalid-" + suffix, Duration.ofSeconds(10));
            assertTrue(dead.isPresent(), "Un message invalide doit être conservé dans le DLT.");
            assertEquals(invalid, dead.get().value(),
                    "Le message original doit être conservé tel quel, avec ses identifiants.");
            assertEquals(1, listenerCalls.get(),
                    "Une erreur non reessayable ne doit pas être rejouée.");
        } finally {
            container.stop();
            producerHandle.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void unEchecDePublicationDltNeValidePasLOffsetEtNePerdPasLeMessage()
            throws Exception {
        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.dltfail." + suffix;
        var dlt = "payment.succeeded.dltfail." + suffix + "-dlt";
        var bookingId = UUID.randomUUID();
        var correlation = suffix.toString();
        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        createTopics(topic, dlt);

        var producerHandle = producerHandle();
        var producer = producerHandle.template();

        var failingProducer = (KafkaTemplate<String, String>) Mockito.mock(KafkaTemplate.class);
        Mockito.when(failingProducer.send(anyString(), any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("DLT indisponible")));
        Mockito.doReturn(CompletableFuture.failedFuture(new IllegalStateException("DLT indisponible")))
                .when(failingProducer).send(any(org.apache.kafka.clients.producer.ProducerRecord.class));

        var firstContainer = container(
                topic,
                "booking-dltfail-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(
                        operations(failingProducer), 50, 2, dlt),
                record -> listener.onPaymentSucceeded(record.value())
        );

        try {
            producer.send(topic, bookingId.toString(),
                    paymentMessage(UUID.randomUUID(), UUID.randomUUID(), bookingId, correlation))
                    .get(10, TimeUnit.SECONDS);

            firstContainer.start();

            assertTrue(readOne(dlt, "dlt-fail-check-" + suffix, Duration.ofSeconds(5)).isEmpty(),
                    "La publication DLT ayant échoué, le topic DLT doit rester vide.");
        } finally {
            firstContainer.stop();
        }

        // Le message n'est pas perdu : sans offset validé, il est redélivré
        // au redémarrage du consommateur avec la même politique de reprise.
        seedPendingBooking(bookingId, "dltfail-" + suffix);
        var recovered = container(
                topic,
                "booking-dltfail-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(
                        operations(producer), 50, 2, dlt),
                record -> listener.onPaymentSucceeded(record.value())
        );

        try {
            recovered.start();
            assertEquals("CONFIRMED", awaitConfirmedStatus(bookingId));
        } finally {
            recovered.stop();
            producerHandle.close();
        }
    }

    @Test
    void retraitementControleDuDltSansDoubleConfirmation() throws Exception {
        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.replay." + suffix;
        var dlt = "payment.succeeded.replay." + suffix + "-dlt";
        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var correlation = suffix.toString();
        var listenerCalls = new AtomicInteger();
        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        createTopics(topic, dlt);

        var producerHandle = producerHandle();
        var producer = producerHandle.template();

        // 1. Un échec définitif conserve le message original dans le DLT.
        var failureContainer = container(
                topic,
                "booking-replay-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(operations(producer), 50, 2, dlt),
                recordingListener(listener, listenerCalls)
        );

        var deadMessage = new String[1];
        try {
            producer.send(topic, bookingId.toString(),
                    paymentMessage(UUID.randomUUID(), paymentId, bookingId, correlation))
                    .get(10, TimeUnit.SECONDS);

            failureContainer.start();

            var dead = readOne(dlt, "dlt-replay-" + suffix, Duration.ofSeconds(20));
            assertTrue(dead.isPresent(), "Le message doit d'abord être conservé dans le DLT.");
            assertEquals(paymentId.toString(),
                    objectMapper.readTree(dead.get().value()).path("paymentId").asString());
            deadMessage[0] = dead.get().value();
        } finally {
            failureContainer.stop();
        }

        // 2. Retraitement contrôlé : la cause est corrigée (réservation créée),
        //    puis le message original est réinjecté tel quel, deux fois.
        seedPendingBooking(bookingId, "replay-" + suffix);

        var replayCalls = new AtomicInteger();
        var replayContainer = container(
                topic,
                "booking-replay2-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(operations(producer), 50, 2, dlt),
                recordingListener(listener, replayCalls)
        );

        try {
            producer.send(topic, bookingId.toString(), deadMessage[0]).get(10, TimeUnit.SECONDS);
            producer.send(topic, bookingId.toString(), deadMessage[0]).get(10, TimeUnit.SECONDS);

            replayContainer.start();

            assertEquals("CONFIRMED", awaitConfirmedStatus(bookingId));
            assertEquals(paymentId.toString(), jdbc.queryForObject(
                    "SELECT payment_reference FROM booking WHERE id = ?", String.class, bookingId));

            assertEquals(1L, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM booking_outbox
                    WHERE booking_id = ? AND event_type = 'BookingConfirmed'
                    """, Long.class, bookingId).longValue());

            var envelope = objectMapper.readTree(storedEnvelope(bookingId));
            assertEquals(correlation, envelope.path("correlationId").asString());
            assertEquals(correlation, storedCorrelation(bookingId));
        } finally {
            replayContainer.stop();
            producerHandle.close();
        }
    }

    @Test
    void correlationIdInvalideAtteintLeDltSansConfirmerBooking()
            throws Exception {

        var suffix = UUID.randomUUID();
        var topic = "payment.succeeded.invalid-correlation." + suffix;
        var dlt = topic + "-dlt";
        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var listenerCalls = new AtomicInteger();

        var listener = new PaymentSucceededListener(
                objectMapper, confirmation
        );

        createTopics(topic, dlt);
        seedPendingBooking(bookingId, "invalid-correlation-" + suffix);

        var invalid = paymentMessage(
                UUID.randomUUID(),
                paymentId,
                bookingId,
                "invalid-correlation-id"
        );

        var producerHandle = producerHandle();
        var producer = producerHandle.template();

        var container = container(
                topic,
                "booking-invalid-correlation-" + suffix,
                BookingKafkaErrorConfiguration.bookingErrorHandler(
                        operations(producer), 50, 2, dlt
                ),
                recordingListener(listener, listenerCalls)
        );

        try {
            producer.send(topic, bookingId.toString(), invalid)
                    .get(10, TimeUnit.SECONDS);

            container.start();

            var dead = readOne(
                    dlt,
                    "dlt-invalid-correlation-" + suffix,
                    Duration.ofSeconds(20)
            );

            assertTrue(dead.isPresent());
            assertEquals(invalid, dead.get().value());
            assertEquals(bookingId.toString(), dead.get().key());
            assertEquals(1, listenerCalls.get());

            assertEquals("PENDING_PAYMENT", jdbc.queryForObject(
                    "SELECT status FROM booking WHERE id = ?",
                    String.class, bookingId
            ));

            assertEquals(0L, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM booking_outbox
                    WHERE booking_id = ?
                    AND event_type = 'BookingConfirmed'
                    """, Long.class, bookingId).longValue());

        } finally {
            container.stop();
            producerHandle.close();
        }
    }
}
