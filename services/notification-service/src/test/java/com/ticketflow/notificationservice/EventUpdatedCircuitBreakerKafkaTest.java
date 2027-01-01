package com.ticketflow.notificationservice;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.notificationservice.client.EventNotificationClient;
import com.ticketflow.notificationservice.client.FeignCircuitBreakerCapability;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse;
import com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse;

import feign.Client;
import feign.Feign;
import feign.FeignException;
import feign.Retryer;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

import org.junit.jupiter.api.Test;

import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class EventUpdatedCircuitBreakerKafkaTest {

    private static final String TOPIC = "event.updated.resilience-test";
    private static final String DLT = TOPIC + ".DLT";

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfig {
    }

    @Test
    void recoversAfterCircuitOpensAndPersistsExactlyOneNotice()
            throws Exception {

        UUID eventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant oldStart = now.plus(Duration.ofDays(3));
        Instant newStart = now.plus(Duration.ofDays(4));
        Instant oldEnd = oldStart.plus(Duration.ofHours(2));
        Instant newEnd = newStart.plus(Duration.ofHours(2));
        Duration lead = Duration.ofHours(24);

        var booking = new EventReminderPlanner.BookingSnapshot(
                bookingId, customerId, eventId, "CONFIRMED");

        var oldEvent = new EventReminderPlanner.EventSnapshot(
                eventId, oldStart, "PUBLISHED");

        var snapshot = new EventNotificationSnapshotResponse(
                eventId, "PUBLISHED", newStart, newEnd,
                1L, "Salle Atlas", 7L, 3L);

        var updated = new EventUpdatedEvent(
                UUID.randomUUID(), eventId, "EventUpdated",
                now, UUID.randomUUID().toString(), 1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                new EventUpdatedEvent.DateChange(
                                        oldStart, newStart),
                                new EventUpdatedEvent.DateChange(
                                        oldEnd, newEnd),
                                null)));

        var mapper = JsonMapper.builder().build();

        var db = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("event-updated-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL")
                .addScript("db/migration/V1__create_notification_request.sql")
                .addScript("db/migration/V2__add_notification_delivery_attempts.sql")
                .addScript("db/migration/V3__add_delivery_start_timestamp.sql")
                .addScript("db/migration/V4__create_event_reminder.sql")
                .addScript("db/migration/V5__add_event_reminder_delivery.sql")
                .addScript("db/migration/V6__create_event_change_notice.sql")
                .addScript("db/migration/V7__one_reminder_per_booking.sql")
                .addScript("db/migration/V8__add_reminder_planning.sql")
                .addScript("db/migration/V9__add_event_change_metadata.sql")
                .addScript("db/migration/V10__create_event_change_version.sql")
                .addScript("db/migration/V11__add_reminder_cancellation.sql")
                .addScript("db/migration/V12__add_notification_schedule_version.sql")
                .build();

        var jdbc = new JdbcTemplate(db);
        var reminders = new EventReminderRepository(jdbc);

        String confirmedJson = """
                {
                  "eventId": "%s",
                  "eventType": "BookingConfirmed",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "payload": {
                    "bookingId": "%s",
                    "customerId": "%s"
                  }
                }
                """.formatted(
                    UUID.randomUUID(),
                    now.minus(Duration.ofDays(1)),
                    bookingId,
                    bookingId,
                    customerId
                );

        var confirmed = mapper.readValue(
                confirmedJson, BookingConfirmedEvent.class);

        new NotificationRequestRepository(jdbc)
                .enqueueConfirmation(confirmed);

        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM notification_request
                WHERE booking_id = ?
                  AND customer_id = ?
                  AND channel = 'EMAIL'
                  AND booking_confirmed_at IS NOT NULL
                """, Integer.class, bookingId, customerId))
                .isEqualTo(1);

        var initialReminder = new EventReminderPlanner()
                .plan(booking, oldEvent, now, lead)
                .orElseThrow();

        assertThat(reminders.schedule(initialReminder)).isTrue();

        var httpRequests = new AtomicInteger();
        var lookupAttempts = new AtomicInteger();
        var blockedAttempts = new AtomicInteger();
        var healthy = new AtomicBoolean(false);
        var primed = new AtomicBoolean(false);

        byte[] responseBody = mapper.writeValueAsString(snapshot)
                .getBytes(StandardCharsets.UTF_8);

        var server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext(
                "/api/v1/internal/events/", exchange -> {
                    httpRequests.incrementAndGet();
                    try {
                        if (!healthy.get()) {
                            exchange.sendResponseHeaders(503, -1);
                        } else {
                            exchange.getResponseHeaders().set(
                                    "Content-Type", "application/json");
                            exchange.sendResponseHeaders(
                                    200, responseBody.length);
                            exchange.getResponseBody().write(responseBody);
                        }
                    } finally {
                        exchange.close();
                    }
                });

        var broker = new EmbeddedKafkaKraftBroker(1, 1);
        String group = "notification-resilience-" + UUID.randomUUID();

        try {
            server.start();
            broker.afterPropertiesSet();
            broker.addTopics(TOPIC, DLT);

            try (var context = new AnnotationConfigApplicationContext()) {

                context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("resilience-test", Map.of(
                                "test.kafka.bootstrap",
                                broker.getBrokersAsString(),
                                "notification.event-updated.enabled", "true",
                                "notification.event.enabled", "true",
                                "notification.booking.enabled", "true",
                                "notification.kafka.topics.event-updated", TOPIC,
                                "notification.kafka.topics.event-updated-dlt", DLT,
                                "notification.kafka.group-id", group,
                                "notification.kafka.retry.backoff-ms", "3000",
                                "notification.kafka.retry.max-retries", "3"
                        )));

                context.registerBean(ObjectMapper.class, () -> mapper);
                context.registerBean(JdbcTemplate.class, () -> jdbc);

                context.registerBean(
                        PlatformTransactionManager.class,
                        () -> new DataSourceTransactionManager(db));

                context.registerBean(
                        EventReminderRepository.class, () -> reminders);

                var bookings = mock(BookingNotificationLookup.class);

                when(bookings.confirmedBookingsPage(eventId, 0, 50))
                        .thenReturn(new NotificationEventBookingsPageResponse(
                                List.of(new NotificationBookingSummaryResponse(
                                        bookingId, customerId, "CONFIRMED")),
                                0, 50, 1L, 1));

                context.registerBean(
                        BookingNotificationLookup.class, () -> bookings);

                context.registerBean(EventNotificationLookup.class, () -> {

                    var client = Feign.builder()
                            .client(new Client.Default(null, null))
                            .contract(new SpringMvcContract())
                            .retryer(Retryer.NEVER_RETRY)
                            .decoder((response, type) -> mapper.readValue(
                                    response.body().asInputStream(),
                                    EventNotificationSnapshotResponse.class))
                            .addCapability(context.getBean(
                                    FeignCircuitBreakerCapability.class))
                            .target(
                                    EventNotificationClient.class,
                                    "http://127.0.0.1:"
                                            + server.getAddress().getPort());

                    var lookup = spy(new EventNotificationLookup(client));

                    doAnswer(invocation -> {
                        lookupAttempts.incrementAndGet();

                        // Open the real circuit immediately before the
                        // first EventUpdated lookup.
                        if (primed.compareAndSet(false, true)) {
                            for (int i = 0; i < 10; i++) {
                                var failure = assertThrows(
                                        FeignException.class,
                                        () -> client.findNotificationSnapshot(
                                                eventId));

                                assertThat(failure.status()).isEqualTo(503);
                            }

                            assertThat(httpRequests.get()).isEqualTo(10);

                            // Event recovers while the circuit is still open.
                            healthy.set(true);
                        }

                        int before = httpRequests.get();

                        try {
                            return invocation.callRealMethod();
                        } catch (IllegalStateException failure) {
                            if (httpRequests.get() == before) {
                                blockedAttempts.incrementAndGet();
                            }
                            throw failure;
                        }
                    }).when(lookup).findSnapshot(eventId);

                    return lookup;
                });

                context.register(
                        TransactionConfig.class,
                        BookingConfirmedKafkaTest.KafkaTestConfiguration.class,
                        FeignCircuitBreakerCapability.class,
                        EventChangeVersionRepository.class,
                        EventChangeNoticeRepository.class,
                        EventUpdatedKafkaConfiguration.class,
                        EventUpdatedProcessor.class,
                        EventUpdatedListener.class
                );

                context.refresh();

                @SuppressWarnings("unchecked")
                KafkaTemplate<String, String> kafka =
                        context.getBean(KafkaTemplate.class);

                String message = mapper.writeValueAsString(updated);

                kafka.send(TOPIC, eventId.toString(), message)
                        .get(10, TimeUnit.SECONDS);

                kafka.send(TOPIC, eventId.toString(), message)
                        .get(10, TimeUnit.SECONDS);

                var partition = new TopicPartition(TOPIC, 0);
                var dltPartition = new TopicPartition(DLT, 0);

                try (var consumer = new KafkaConsumer<String, String>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                broker.getBrokersAsString(),
                                ConsumerConfig.GROUP_ID_CONFIG, group,
                                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                                false
                        ),
                        new StringDeserializer(),
                        new StringDeserializer())) {

                    long deadline = System.nanoTime()
                            + Duration.ofSeconds(45).toNanos();

                    boolean processed = false;

                    while (System.nanoTime() < deadline) {
                        var offset = consumer.committed(
                                Set.of(partition)).get(partition);

                        if (offset != null && offset.offset() >= 2L) {
                            processed = true;
                            break;
                        }
                        Thread.sleep(200);
                    }

                    assertThat(processed)
                            .as("Both Kafka records must be processed")
                            .isTrue();

                    assertThat(consumer.endOffsets(List.of(dltPartition))
                            .get(dltPartition)).isZero();
                }

                assertThat(blockedAttempts.get()).isGreaterThanOrEqualTo(1);
                assertThat(lookupAttempts.get()).isGreaterThan(2);

                assertThat(reminders.findDue(
                        oldStart.minus(lead), 10)).isEmpty();

                var rescheduled = reminders.findDue(
                        newStart.minus(lead), 10);

                System.out.println("EXPECTED NEW START: " + newStart);
                System.out.println("EXPECTED NEW DUE: " + newStart.minus(lead));
                System.out.println("REMINDERS SQL: " + jdbc.queryForList(
                        "SELECT * FROM event_reminder"));
                System.out.println("NOTICES SQL: " + jdbc.queryForList(
                        "SELECT notice_type, status, schedule_version FROM event_change_notice"));
                System.out.println("VERSIONS SQL: " + jdbc.queryForList(
                        "SELECT * FROM event_change_version"));

                assertThat(rescheduled).hasSize(1);
                assertThat(rescheduled.getFirst().eventStart())
                        .isEqualTo(newStart);

                assertThat(rescheduled.getFirst().dueAt())
                        .isEqualTo(newStart.minus(lead));

                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM event_reminder
                        WHERE booking_id = ?
                        """, Integer.class, bookingId)).isEqualTo(1);

                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM event_change_notice
                        WHERE event_id = ?
                          AND booking_id = ?
                          AND notice_type = 'UPDATED'
                          AND schedule_version = 3
                        """, Integer.class, eventId, bookingId)).isEqualTo(1);

                assertThat(jdbc.queryForObject("""
                        SELECT last_processed_schedule_version
                        FROM event_change_version
                        WHERE event_id = ?
                        """, Long.class, eventId)).isEqualTo(3L);

                verify(bookings, times(1))
                        .confirmedBookingsPage(eventId, 0, 50);

                System.out.println("Blocked attempts: "
                        + blockedAttempts.get());
                System.out.println("Kafka retry recovered: true");
                System.out.println("Reminder rescheduled: true");
                System.out.println("Change notices: 1");
                System.out.println("Duplicate prevented: true");
                System.out.println("DLT messages: 0");
            }

        } finally {
            try {
                broker.destroy();
            } finally {
                server.stop(0);
                db.shutdown();
            }
        }
    }
}
