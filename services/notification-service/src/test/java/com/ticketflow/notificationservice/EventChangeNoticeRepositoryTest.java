package com.ticketflow.notificationservice;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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

class EventChangeNoticeRepositoryTest {
    private EmbeddedDatabase db;
    private JdbcTemplate jdbc;
    private EventChangeNoticeRepository repository;
    private final UUID changeId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private final Instant date = Instant.parse("2027-02-10T18:00:00Z");
    private final Instant now = Instant.now().plusSeconds(5);
    private final EventReminderPlanner.BookingSnapshot booking = new EventReminderPlanner.BookingSnapshot(bookingId, customerId, eventId, "CONFIRMED");

    @BeforeEach
    void setup() {
        db = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).setName("changes-" + UUID.randomUUID() + ";MODE=PostgreSQL")
                .addScript("db/migration/V6__create_event_change_notice.sql").build();
        jdbc = new JdbcTemplate(db);
        repository = new EventChangeNoticeRepository(jdbc);
    }

    @AfterEach
    void close() { db.shutdown(); }

    @Test
    void deduplicatesChangePerBookingButAllowsAnotherAffectedBooking() {
        assertThat(repository.enqueue(changeId, change(), booking)).isTrue();
        assertThat(repository.enqueue(changeId, change(), booking)).isFalse();
        assertThat(repository.enqueue(changeId, change(), new EventReminderPlanner.BookingSnapshot(UUID.randomUUID(), UUID.randomUUID(), eventId, "CONFIRMED"))).isTrue();
        assertThat(repository.findDue(now)).hasSize(2);
    }

    @Test
    void sendsCancellationOnceWithCurrentPreferences() {
        repository.enqueue(changeId, change(), booking);
        var sent = new ArrayList<UUID>();
        var worker = worker(now, true, (id, email) -> {
            assertThat(email.to()).isEqualTo("client@example.test");
            assertThat(email.body()).contains("annulé");
            sent.add(id);
        });
        worker.processDue();
        worker.processDue();
        assertThat(sent).hasSize(1);
        assertThat(status()).isEqualTo("SENT");
    }

    @Test
    void skipsWhenCustomerDisablesChangeNotifications() {
        repository.enqueue(changeId, change(), booking);
        worker(now, false, (id, email) -> { throw new AssertionError("Unexpected send"); }).processDue();
        assertThat(status()).isEqualTo("SKIPPED");
    }

    @Test
    void boundsRetriesAndReusesTheDeliveryKey() {
        repository.enqueue(changeId, change(), booking);
        var keys = new ArrayList<UUID>();
        BookingConfirmationDelivery.EmailSender sender = (id, email) -> { keys.add(id); throw new IllegalStateException("Unavailable"); };
        worker(now, true, sender).processDue();
        worker(now.plusSeconds(1), true, sender).processDue();
        assertThat(keys).hasSize(1);
        worker(now.plusSeconds(31), true, sender).processDue();
        worker(now.plusSeconds(62), true, sender).processDue();
        worker(now.plusSeconds(93), true, sender).processDue();
        assertThat(keys).hasSize(3).containsOnly(keys.getFirst());
        assertThat(status()).isEqualTo("FAILED");
    }

    private EventChangePlanner.Change change() {
        var venue = new EventChangePlanner.VenueSnapshot(1L, "Salle A");
        var before = new EventChangePlanner.EventSnapshot(eventId, date, date.plusSeconds(3600), venue, "PUBLISHED");
        var after = new EventChangePlanner.EventSnapshot(eventId, date, date.plusSeconds(3600), venue, "CANCELLED");
        return new EventChangePlanner().detect(before, after).orElseThrow();
    }

    private EventChangeNoticeWorker worker(Instant time, boolean enabled, BookingConfirmationDelivery.EmailSender sender) {
        return new EventChangeNoticeWorker(repository, (c, b, customer, e) -> {
            assertThat(customer).isEqualTo(customerId);
            return new EventChangeNoticeWorker.Recipient("client@example.test", enabled, true);
        }, sender, Clock.fixed(time, ZoneOffset.UTC), new DataSourceTransactionManager(db));
    }

    private String status() { return jdbc.queryForObject("SELECT status FROM event_change_notice", String.class); }
}
