package com.ticketflow.notificationservice;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class BookingConfirmedKafkaTest {

    private static final String TOPIC =
            "booking.confirmed.notification-kafka-test";

    private static final String DLT =
            "booking.confirmed.notification-kafka-test.DLT";

    @Configuration(proxyBeanMethods = false)
    @EnableKafka
    static class KafkaTestConfiguration {

        @Bean
        ConsumerFactory<String, String> consumerFactory(
                @Value("${test.kafka.bootstrap}") String brokers
        ) {
            return new DefaultKafkaConsumerFactory<>(Map.of(
                    ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers,
                    ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                    ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                    ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                    StringDeserializer.class,
                    ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                    StringDeserializer.class
            ));
        }

        @Bean
        DefaultKafkaProducerFactory<String, String> producerFactory(
                @Value("${test.kafka.bootstrap}") String brokers
        ) {
            return new DefaultKafkaProducerFactory<>(Map.of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers,
                    ProducerConfig.ACKS_CONFIG, "all",
                    ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                    StringSerializer.class,
                    ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                    StringSerializer.class
            ));
        }

        @Bean
        KafkaTemplate<String, String> kafkaTemplate(
                DefaultKafkaProducerFactory<String, String> producerFactory
        ) {
            return new KafkaTemplate<>(producerFactory);
        }
    }

    @Test
    void retriesPublishesToDltAndContinuesWithoutDuplicates()
            throws Exception {

        var broker = new EmbeddedKafkaKraftBroker(1, 1);

        var database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName(
                        "notification-kafka-" + UUID.randomUUID()
                                + ";MODE=PostgreSQL"
                )
                .addScript("db/migration/V1__create_notification_request.sql")
                .addScript("db/migration/V2__add_notification_delivery_attempts.sql")
                .addScript("db/migration/V3__add_delivery_start_timestamp.sql")
                .addScript("db/migration/V8__add_reminder_planning.sql")
                .build();

        var jdbc = new JdbcTemplate(database);
        var repository = spy(new NotificationRequestRepository(jdbc));

        UUID transientEvent = UUID.randomUUID();
        UUID failedEvent = UUID.randomUUID();
        UUID validEvent = UUID.randomUUID();
        UUID markerEvent = UUID.randomUUID();

        UUID transientBooking = UUID.randomUUID();
        UUID failedBooking = UUID.randomUUID();
        UUID validBooking = UUID.randomUUID();
        UUID markerBooking = UUID.randomUUID();
        UUID wrongKeyBooking = UUID.randomUUID();

        var recoveredAttempts = new AtomicInteger();
        var failedAttempts = new AtomicInteger();

        doAnswer(invocation -> {

            BookingConfirmedEvent event = invocation.getArgument(0);

            if (transientEvent.equals(event.eventId())) {
                if (recoveredAttempts.incrementAndGet() == 1) {
                    throw new IllegalStateException(
                            "Simulated temporary database failure"
                    );
                }
            }

            if (failedEvent.equals(event.eventId())) {
                failedAttempts.incrementAndGet();
                throw new IllegalStateException(
                        "Simulated permanent database failure"
                );
            }

            return invocation.callRealMethod();

        }).when(repository).enqueueConfirmation(
                any(BookingConfirmedEvent.class)
        );

        try {
            broker.afterPropertiesSet();
            broker.addTopics(TOPIC, DLT);

            try (var context = new AnnotationConfigApplicationContext()) {

                context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("kafka-test", Map.of(
                                "test.kafka.bootstrap",
                                broker.getBrokersAsString(),
                                "notification.booking-listener.enabled",
                                "true",
                                "notification.kafka.topics.booking-confirmed",
                                TOPIC,
                                "notification.kafka.topics.booking-confirmed-dlt",
                                DLT,
                                "notification.kafka.booking-group-id",
                                "notification-test-" + UUID.randomUUID(),
                                "notification.kafka.retry.backoff-ms",
                                "100",
                                "notification.kafka.retry.max-retries",
                                "2"
                        ))
                );

                context.registerBean(
                        ObjectMapper.class,
                        () -> JsonMapper.builder().build()
                );

                context.registerBean(
                        NotificationRequestRepository.class,
                        () -> repository
                );

                context.register(
                        KafkaTestConfiguration.class,
                        BookingConfirmedKafkaConfiguration.class,
                        BookingConfirmedListener.class
                );

                context.refresh();

                @SuppressWarnings("unchecked")
                KafkaTemplate<String, String> kafka =
                        context.getBean(KafkaTemplate.class);

                String malformed = "{";

                String wrongKeyMessage = message(
                        UUID.randomUUID(), wrongKeyBooking
                );

                String failedMessage = message(
                        failedEvent, failedBooking
                );

                String validMessage = message(
                        validEvent, validBooking
                );

                send(kafka, UUID.randomUUID().toString(), malformed);

                send(kafka, "incorrect-key", wrongKeyMessage);

                send(kafka, transientBooking.toString(),
                        message(transientEvent, transientBooking));

                send(kafka, failedBooking.toString(), failedMessage);

                send(kafka, validBooking.toString(), validMessage);

                // Replay du meme evenement.
                send(kafka, validBooking.toString(), validMessage);

                // Le marqueur confirme que le consommateur a poursuivi
                // le traitement apres les erreurs et le rejeu.
                send(kafka, markerBooking.toString(),
                        message(markerEvent, markerBooking));

                awaitPersistence(jdbc, markerEvent);

                assertThat(recoveredAttempts.get()).isEqualTo(2);
                assertThat(failedAttempts.get()).isEqualTo(3);

                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM notification_request
                        """, Integer.class)).isEqualTo(3);

                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM notification_request
                        WHERE event_id = ?
                        """, Integer.class, validEvent)).isEqualTo(1);

                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM notification_request
                        WHERE event_id = ?
                        """, Integer.class, failedEvent)).isZero();

                verify(repository, times(2)).enqueueConfirmation(
                        argThat(event ->
                                validEvent.equals(event.eventId()))
                );

                var deadLetters = readDeadLetters(broker);

                assertThat(deadLetters)
                        .extracting(ConsumerRecord::value)
                        .containsExactlyInAnyOrder(
                                malformed,
                                wrongKeyMessage,
                                failedMessage
                        );

                assertThat(context.getBean(
                        KafkaListenerEndpointRegistry.class
                ).getListenerContainers())
                        .isNotEmpty()
                        .allMatch(container -> container.isRunning());
            }

        } finally {
            try {
                broker.destroy();
            } finally {
                database.shutdown();
            }
        }
    }

    private void send(
            KafkaTemplate<String, String> kafka,
            String key,
            String message
    ) throws Exception {

        kafka.send(TOPIC, key, message)
                .get(10, TimeUnit.SECONDS);
    }

    private void awaitPersistence(
            JdbcTemplate jdbc,
            UUID eventId
    ) throws Exception {

        long deadline = System.nanoTime()
                + Duration.ofSeconds(30).toNanos();

        while (System.nanoTime() < deadline) {

            Integer count = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM notification_request
                    WHERE event_id = ?
                    """, Integer.class, eventId);

            if (Integer.valueOf(1).equals(count)) {
                return;
            }

            Thread.sleep(100);
        }

        throw new AssertionError(
                "Valid marker was not persisted"
        );
    }

    private List<ConsumerRecord<String, String>> readDeadLetters(
            EmbeddedKafkaKraftBroker broker
    ) {

        var records = new ArrayList<ConsumerRecord<String, String>>();

        try (var consumer = new KafkaConsumer<String, String>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        broker.getBrokersAsString(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "dlt-test-" + UUID.randomUUID(),
                        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                        false
                ),
                new StringDeserializer(),
                new StringDeserializer()
        )) {

            var partition = new TopicPartition(DLT, 0);

            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));

            long deadline = System.nanoTime()
                    + Duration.ofSeconds(15).toNanos();

            while (records.size() < 3
                    && System.nanoTime() < deadline) {

                consumer.poll(Duration.ofMillis(200))
                        .forEach(records::add);
            }

            assertThat(consumer.endOffsets(List.of(partition))
                    .get(partition)).isEqualTo(3L);
        }

        return records;
    }

    private String message(UUID eventId, UUID bookingId) {

        return """
                {
                  "eventId": "%s",
                  "eventType": "BookingConfirmed",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-08T20:00:00Z",
                  "aggregateId": "%s",
                  "payload": {
                    "bookingId": "%s",
                    "customerId": "%s"
                  }
                }
                """.formatted(
                eventId,
                bookingId,
                bookingId,
                UUID.randomUUID()
        );
    }
}
