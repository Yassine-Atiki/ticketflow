package com.ticketflow.notificationservice;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(
    named = "NOTIFICATION_REMINDER_LIVE",
    matches = "true"
)
class EventReminderLiveTest {

    @Test
    void sendsOneRealReminderWithoutDuplicate() {

        String apiKey = required("NOTIFICATION_RESEND_API_KEY");
        String from = required("NOTIFICATION_EMAIL_FROM");
        String to = required("NOTIFICATION_TEST_EMAIL_TO");

        var db = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("reminder-live-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL")
                .addScript("db/migration/V4__create_event_reminder.sql")
                .addScript("db/migration/V5__add_event_reminder_delivery.sql")
                .addScript("db/migration/V7__one_reminder_per_booking.sql")
                .build();

        try {
            var jdbc = new JdbcTemplate(db);
            var repository = new EventReminderRepository(jdbc);
            var manager = new DataSourceTransactionManager(db);

            Instant due = Instant.now()
                    .truncatedTo(ChronoUnit.SECONDS);

            Instant start = due.plus(Duration.ofHours(24));

            UUID eventId = UUID.randomUUID();

            var booking = new EventReminderPlanner.BookingSnapshot(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    eventId,
                    "CONFIRMED"
            );

            var event = new EventReminderPlanner.EventSnapshot(
                    eventId, start, "PUBLISHED"
            );

            var planner = new EventReminderPlanner();

            var reminder = planner.plan(
                    booking,
                    event,
                    due.minusSeconds(1),
                    Duration.ofHours(24)
            ).orElseThrow();

            assertThat(repository.schedule(reminder)).isTrue();
            assertThat(repository.schedule(reminder)).isFalse();

            assertThat(repository.findDue(
                    due.minusSeconds(1), 10)).isEmpty();

            assertThat(repository.findDue(due, 10))
                    .containsExactly(reminder);

            var httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

            var factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofSeconds(10));

            var restClient = RestClient.builder()
                    .baseUrl("https://api.resend.com")
                    .requestFactory(factory)
                    .build();

            var realSender = new ResendEmailSender(
                    restClient, apiKey, from
            );

            var attempts = new AtomicInteger();

            var worker = new EventReminderWorker(
                    repository,
                    r -> new EventReminderWorker.Context(
                            booking, event, to, true),
                    (key, email) -> {
                        attempts.incrementAndGet();
                        System.out.println(
                                "Reminder idempotency UUID: " + key);
                        realSender.send(key, email);
                    },
                    Clock.fixed(due, ZoneOffset.UTC),
                    manager
            );

            worker.processDue();

            String result = jdbc.queryForObject(
                    "SELECT status FROM event_reminder",
                    String.class
            );

            assertThat(result)
                    .as("Inspect Resend dashboard before rerunning if not SENT")
                    .isEqualTo("SENT");

            assertThat(attempts.get()).isEqualTo(1);

            worker.processDue();

            assertThat(attempts.get()).isEqualTo(1);

            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_reminder",
                    Integer.class
            )).isEqualTo(1);

            System.out.println("Reminder status: SENT");
            System.out.println("Provider calls: 1");
            System.out.println("Duplicate prevented: true");

        } finally {
            db.shutdown();
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Missing environment variable: " + name);
        }
        return value;
    }
}
