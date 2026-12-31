package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.ticketflow.notificationservice.EventChangePlanner.Kind.*;

class EventChangePlannerTest {
    private final EventChangePlanner planner = new EventChangePlanner();
    private final UUID eventId = UUID.randomUUID();
    private final Instant start = Instant.parse("2027-02-10T18:00:00Z");
    private final EventChangePlanner.VenueSnapshot venue = new EventChangePlanner.VenueSnapshot(1L, "Salle A");
    private final EventChangePlanner.VenueSnapshot newVenue = new EventChangePlanner.VenueSnapshot(2L, "Salle B");

    @Test
    void detectsCancellation() {
        var change = planner.detect(event(start, venue, "PUBLISHED"), event(start, venue, "CANCELLED")).orElseThrow();
        assertThat(change.kinds()).containsExactly(CANCELLED);
        assertThat(planner.prepare(change, booking("CONFIRMED"), "client@example.test", true).orElseThrow().body()).contains("annulé");
    }

    @Test
    void combinesDateAndVenueChangesInOneNotification() {
        var change = planner.detect(event(start, venue, "PUBLISHED"), event(start.plusSeconds(3600), newVenue, "PUBLISHED")).orElseThrow();
        assertThat(change.kinds()).containsExactlyInAnyOrder(DATE_CHANGED, VENUE_CHANGED);
        assertThat(planner.prepare(change, booking("CONFIRMED"), "client@example.test", true).orElseThrow().body())
                .contains("Salle B", start.plusSeconds(3600).toString());
    }

    @Test
    void ignoresUnchangedEventsAndSalesClosureAlone() {
        assertThat(planner.detect(event(start, venue, "PUBLISHED"), event(start, venue, "PUBLISHED"))).isEmpty();
        assertThat(planner.detect(event(start, venue, "PUBLISHED"), event(start, venue, "CLOSED"))).isEmpty();
    }

    @Test
    void respectsNotificationPreferencesAndBookingEligibility() {
        var change = planner.detect(event(start, venue, "PUBLISHED"), event(start, newVenue, "PUBLISHED")).orElseThrow();
        assertThat(planner.prepare(change, booking("CONFIRMED"), "client@example.test", false)).isEmpty();
        assertThat(planner.prepare(change, booking("CANCELLED"), "client@example.test", true)).isEmpty();
        assertThatThrownBy(() -> planner.prepare(change, booking("CONFIRMED"), "", true)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void ignoresDraftEditsAndRepeatedCancellation() {
        assertThat(planner.detect(event(start, venue, "DRAFT"), event(start, newVenue, "DRAFT"))).isEmpty();
        assertThat(planner.detect(event(start, venue, "CANCELLED"), event(start, venue, "CANCELLED"))).isEmpty();
    }

    private EventChangePlanner.EventSnapshot event(Instant date, EventChangePlanner.VenueSnapshot location, String status) {
        return new EventChangePlanner.EventSnapshot(eventId, date, date.plusSeconds(7200), location, status);
    }

    private EventReminderPlanner.BookingSnapshot booking(String status) {
        return new EventReminderPlanner.BookingSnapshot(UUID.randomUUID(), UUID.randomUUID(), eventId, status);
    }
}
