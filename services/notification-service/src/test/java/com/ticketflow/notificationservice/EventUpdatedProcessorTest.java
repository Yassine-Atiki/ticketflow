package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EventUpdatedProcessorTest {

    private final UUID eventId = UUID.randomUUID();
    private final UUID messageId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    private final Instant oldStart =
            Instant.parse("2027-02-10T18:00:00Z");

    private final Instant newStart =
            Instant.parse("2027-02-11T19:00:00Z");

    private final Instant oldEnd =
            Instant.parse("2027-02-10T20:00:00Z");

    private final Instant newEnd =
            Instant.parse("2027-02-11T21:30:00Z");

    private EventChangeVersionRepository versions;
    private EventNotificationLookup events;
    private BookingNotificationLookup bookings;
    private EventReminderRepository reminders;
    private EventChangeNoticeRepository notices;
    private EventUpdatedProcessor processor;

    @BeforeEach
    void setUp() {

        versions = mock(EventChangeVersionRepository.class);
        events = mock(EventNotificationLookup.class);
        bookings = mock(BookingNotificationLookup.class);
        reminders = mock(EventReminderRepository.class);
        notices = mock(EventChangeNoticeRepository.class);

        processor = new EventUpdatedProcessor(
                versions, events, bookings,
                reminders, notices
        );

        when(versions.advance(
                eq(eventId),
                eq(7L),
                eq(messageId),
                any(Instant.class)
        )).thenReturn(true);
    }

    private EventUpdatedEvent message() {

        return new EventUpdatedEvent(
                messageId,
                eventId,
                "EventUpdated",
                Instant.parse("2027-02-01T10:30:00Z"),
                "test-correlation",
                1,
                new EventUpdatedEvent.Payload(
                        7L,
                        new EventUpdatedEvent.Changes(
                                new EventUpdatedEvent.DateChange(
                                        oldStart, newStart
                                ),
                                new EventUpdatedEvent.DateChange(
                                        oldEnd, newEnd
                                ),
                                null
                        )
                )
        );
    }

    private EventNotificationSnapshotResponse snapshot(
            Long version,
            String status
    ) {
        return new EventNotificationSnapshotResponse(
                eventId,
                status,
                newStart,
                newEnd,
                1L,
                "Salle Atlas",
                version
        );
    }

    @Test
    void validUpdateReschedulesAndEnqueuesNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "PUBLISHED")
                ));

        when(bookings.confirmedBookings(eventId, 0, 50))
                .thenReturn(List.of(
                        new NotificationBookingSummaryResponse(
                                bookingId,
                                customerId,
                                "CONFIRMED"
                        )
                ));

        processor.process(message());

        verify(reminders).reschedulePendingForEvent(
                eq(eventId),
                eq(newStart),
                any(Instant.class)
        );

        verify(notices).enqueueUpdated(
                eq(messageId),
                eq(7L),
                any(EventChangePlanner.Change.class),
                eq(new EventReminderPlanner.BookingSnapshot(
                        bookingId,
                        customerId,
                        eventId,
                        "CONFIRMED"
                ))
        );
    }

    @Test
    void duplicateMessageIsIgnored() {

        when(versions.advance(
                eq(eventId),
                eq(7L),
                eq(messageId),
                any(Instant.class)
        )).thenReturn(false);

        processor.process(message());

        verifyNoInteractions(
                events, bookings, reminders, notices
        );
    }

    @Test
    void newerSnapshotReschedulesWithoutOldNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(8L, "PUBLISHED")
                ));

        processor.process(message());

        verify(reminders).reschedulePendingForEvent(
                eq(eventId),
                eq(newStart),
                any(Instant.class)
        );

        verifyNoInteractions(bookings, notices);
    }

    @Test
    void olderSnapshotIsRejected() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(6L, "PUBLISHED")
                ));

        assertThrows(
                IllegalStateException.class,
                () -> processor.process(message())
        );

        verifyNoInteractions(
                bookings, reminders, notices
        );
    }

    @Test
    void missingVersionIsRejected() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(null, "PUBLISHED")
                ));

        assertThrows(
                IllegalStateException.class,
                () -> processor.process(message())
        );

        verifyNoInteractions(
                bookings, reminders, notices
        );
    }

    @Test
    void cancellationPendingDoesNotPlanNotifications() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "CANCELLATION_PENDING")
                ));

        processor.process(message());

        verifyNoInteractions(
                bookings, reminders, notices
        );
    }

    @Test
    void closedEventCanReceiveChangeNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "CLOSED")
                ));

        when(bookings.confirmedBookings(eventId, 0, 50))
                .thenReturn(List.of(
                        new NotificationBookingSummaryResponse(
                                bookingId,
                                customerId,
                                "CONFIRMED"
                        )
                ));

        processor.process(message());

        verify(notices).enqueueUpdated(
                eq(messageId),
                eq(7L),
                any(EventChangePlanner.Change.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }
}