package com.ticketflow.notificationservice;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class EventReminderPlannerTest {
    private final EventReminderPlanner planner = new EventReminderPlanner();
    private final UUID eventId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final Instant start = Instant.parse("2027-02-10T18:00:00Z");
    private final Instant now = start.minus(Duration.ofDays(2));
    private final Duration lead = Duration.ofHours(24);

    @Test
    void plansBeforeTheEventUsingTheProvidedLeadTime() {
        var reminder = planner.plan(booking("CONFIRMED"), event("PUBLISHED", start), now, lead).orElseThrow();
        assertThat(reminder.dueAt()).isEqualTo(start.minus(lead));
        assertThat(reminder.bookingId()).isEqualTo(bookingId);
        assertThat(planner.canDeliver(reminder, booking("CONFIRMED"), event("PUBLISHED", start), true, now)).isFalse();
        assertThat(planner.canDeliver(reminder, booking("CONFIRMED"), event("PUBLISHED", start), true, reminder.dueAt())).isTrue();
    }

    @Test
    void plansLateConfirmedBookingsImmediatelyButNeverAfterTheEventStarts() {
        Instant late = start.minus(Duration.ofHours(1));
        assertThat(planner.plan(booking("CONFIRMED"), event("PUBLISHED", start), late, lead).orElseThrow().dueAt()).isEqualTo(late);
        assertThat(planner.plan(booking("CONFIRMED"), event("PUBLISHED", start), start, lead)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_PAYMENT", "CANCELLED", "EXPIRED"})
    void doesNotPlanForUnconfirmedBookings(String status) {
        assertThat(planner.plan(booking(status), event("PUBLISHED", start), now, lead)).isEmpty();
    }

    @Test
    void rechecksPreferencesCancellationAndReschedulingBeforeSending() {
        var reminder = planner.plan(booking("CONFIRMED"), event("PUBLISHED", start), now, lead).orElseThrow();
        Instant due = reminder.dueAt();
        assertThat(planner.canDeliver(reminder, booking("CONFIRMED"), event("PUBLISHED", start), false, due)).isFalse();
        assertThat(planner.canDeliver(reminder, booking("CANCELLED"), event("PUBLISHED", start), true, due)).isFalse();
        assertThat(planner.canDeliver(reminder, booking("CONFIRMED"), event("CANCELLED", start), true, due)).isFalse();
        assertThat(planner.canDeliver(reminder, booking("CONFIRMED"), event("PUBLISHED", start.plus(lead)), true, due)).isFalse();
    }

    @Test
    void closedSalesDoNotInvalidateConfirmedBookings() {
        assertThat(planner.plan(booking("CONFIRMED"), event("CLOSED", start), now, lead)).isPresent();
    }

    private EventReminderPlanner.BookingSnapshot booking(String status) {
        return new EventReminderPlanner.BookingSnapshot(bookingId, customerId, eventId, status);
    }

    private EventReminderPlanner.EventSnapshot event(String status, Instant date) {
        return new EventReminderPlanner.EventSnapshot(eventId, date, status);
    }
}
