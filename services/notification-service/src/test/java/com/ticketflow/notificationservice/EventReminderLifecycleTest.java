package com.ticketflow.notificationservice;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EventReminderLifecycleTest {

    private final EventReminderPlanner planner =
            new EventReminderPlanner();

    private final UUID eventId = UUID.randomUUID();

    private final Instant now =
            Instant.parse("2030-06-01T10:00:00Z");

    private final Instant start =
            now.plus(Duration.ofHours(48));

    private final Duration lead = Duration.ofHours(24);

    private final EventReminderPlanner.BookingSnapshot booking =
            new EventReminderPlanner.BookingSnapshot(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    eventId,
                    "CONFIRMED"
            );

    @Test
    void allowsPlanningAndDeliveryForClosedEvents() {

        var event = new EventReminderPlanner.EventSnapshot(
                eventId, start, "CLOSED"
        );

        var reminder = planner.plan(
                booking, event, now, lead
        ).orElseThrow();

        assertEquals(start.minus(lead), reminder.dueAt());

        assertTrue(planner.canDeliver(
                reminder,
                booking,
                event,
                true,
                reminder.dueAt()
        ));
    }

    @Test
    void preventsPlanningDuringCancellation() {

        var event = new EventReminderPlanner.EventSnapshot(
                eventId, start, "CANCELLATION_PENDING"
        );

        assertTrue(planner.plan(
                booking, event, now, lead
        ).isEmpty());
    }

    @Test
    void preventsExistingReminderDeliveryDuringCancellation() {

        var published = new EventReminderPlanner.EventSnapshot(
                eventId, start, "PUBLISHED"
        );

        var reminder = planner.plan(
                booking, published, now, lead
        ).orElseThrow();

        var cancellationPending =
                new EventReminderPlanner.EventSnapshot(
                        eventId, start, "CANCELLATION_PENDING"
                );

        assertFalse(planner.canDeliver(
                reminder,
                booking,
                cancellationPending,
                true,
                reminder.dueAt()
        ));
    }
}