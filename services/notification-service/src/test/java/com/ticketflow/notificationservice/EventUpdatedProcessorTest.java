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

        when(versions.advanceSchedule(
                eq(eventId),
                eq(7L), eq(3L),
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
                        7L, 3L,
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
                version,
                3L
        );
    }

    @Test
    void validUpdateReschedulesAndEnqueuesNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "PUBLISHED")
                ));

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(message());

        verify(reminders).reschedulePendingForEvent(
                eq(eventId),
                eq(newStart),
                any(Instant.class)
        );

        verify(notices).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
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
        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "PUBLISHED")
                ));

        when(versions.advanceSchedule(
                eq(eventId),
                eq(7L),
                eq(3L),
                eq(messageId),
                any(Instant.class)
        )).thenReturn(false);

        processor.process(message());

        verify(events).findSnapshot(eventId);
        verifyNoInteractions(bookings, reminders, notices);
    }

    @Test
    void newerSnapshotPreservesCompleteSchedule() {
        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        new EventNotificationSnapshotResponse(
                                eventId, "PUBLISHED",
                                newStart, newEnd,
                                2L, "Salle Phoceen",
                                8L, 4L
                        )
                ));

        when(versions.advanceSchedule(
                eq(eventId), eq(8L), eq(4L),
                eq(messageId), any(Instant.class)
        )).thenReturn(true);

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(message());

        verify(reminders).reschedulePendingForEvent(
                eq(eventId), eq(newStart), any(Instant.class)
        );

        verify(notices).enqueueScheduleUpdated(
                eq(scheduleNoticeId(4L)),
                eq(8L),
                eq(4L),
                eq(new EventChangePlanner.EventSnapshot(
                        eventId,
                        newStart,
                        newEnd,
                        new EventChangePlanner.VenueSnapshot(
                                2L, "Salle Phoceen"
                        ),
                        "PUBLISHED"
                )),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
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

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(message());

        verify(notices).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }

    // -------------------------------------------------------------------------
    // Change variants: endDate only, venue only, combined changes
    // -------------------------------------------------------------------------

    private EventUpdatedEvent endDateOnlyMessage() {
        return new EventUpdatedEvent(
                messageId, eventId, "EventUpdated",
                Instant.parse("2027-02-01T10:30:00Z"),
                "test-correlation", 1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                null,
                                new EventUpdatedEvent.DateChange(
                                        oldEnd, newEnd
                                ),
                                null
                        )
                )
        );
    }

    private EventUpdatedEvent venueOnlyMessage() {
        return new EventUpdatedEvent(
                messageId, eventId, "EventUpdated",
                Instant.parse("2027-02-01T10:30:00Z"),
                "test-correlation", 1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                null, null,
                                new EventUpdatedEvent.VenueChange(
                                        new EventUpdatedEvent.Venue(
                                                1L, "Salle Atlas"
                                        ),
                                        new EventUpdatedEvent.Venue(
                                                2L, "Salle Phoceen"
                                        )
                                )
                        )
                )
        );
    }

    private EventUpdatedEvent combinedEndAndVenueMessage() {
        return new EventUpdatedEvent(
                messageId, eventId, "EventUpdated",
                Instant.parse("2027-02-01T10:30:00Z"),
                "test-correlation", 1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                null,
                                new EventUpdatedEvent.DateChange(
                                        oldEnd, newEnd
                                ),
                                new EventUpdatedEvent.VenueChange(
                                        new EventUpdatedEvent.Venue(
                                                1L, "Salle Atlas"
                                        ),
                                        new EventUpdatedEvent.Venue(
                                                2L, "Salle Phoceen"
                                        )
                                )
                        )
                )
        );
    }

    /** Snapshot whose dates/venue reflect only the endDate change. */
    private EventNotificationSnapshotResponse endDateChangedSnapshot() {
        return new EventNotificationSnapshotResponse(
                eventId, "PUBLISHED",
                oldStart, newEnd,
                1L, "Salle Atlas", 7L, 3L
        );
    }

    /** Snapshot whose venue reflects only the venue change. */
    private EventNotificationSnapshotResponse venueChangedSnapshot() {
        return new EventNotificationSnapshotResponse(
                eventId, "PUBLISHED",
                oldStart, oldEnd,
                2L, "Salle Phoceen", 7L, 3L
        );
    }

    /** Snapshot reflecting both the endDate and venue changes. */
    private EventNotificationSnapshotResponse endAndVenueChangedSnapshot() {
        return new EventNotificationSnapshotResponse(
                eventId, "PUBLISHED",
                oldStart, newEnd,
                2L, "Salle Phoceen", 7L, 3L
        );
    }

    @Test
    void endDateOnlyChangeEnqueuesOneNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(endDateChangedSnapshot()));

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(endDateOnlyMessage());

        verify(notices, times(1)).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }

    @Test
    void venueOnlyChangeEnqueuesOneNotice() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(venueChangedSnapshot()));

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(venueOnlyMessage());

        verify(notices, times(1)).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }

    @Test
    void combinedEndAndVenueChangesEnqueueASingleNoticePerBooking() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(endAndVenueChangedSnapshot()));

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(combinedEndAndVenueMessage());

        verify(notices, times(1)).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }

    private NotificationBookingSummaryResponse bookingSummary() {
        return new NotificationBookingSummaryResponse(
                bookingId, customerId, "CONFIRMED"
        );
    }

    // -------------------------------------------------------------------------
    // Concurrency with cancellation
    // -------------------------------------------------------------------------

    @Test
    void cancelledSnapshotLeavesRemindersAndNoticesUntouched() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "CANCELLED")
                ));

        processor.process(message());

        // An EventUpdated whose snapshot is CANCELLED must not reschedule
        // reminders nor enqueue change notices: EventCancelled owns that flow.
        verifyNoInteractions(bookings, reminders, notices);
    }

    // -------------------------------------------------------------------------
    // Multi-page recipients
    // -------------------------------------------------------------------------

    @Test
    void enqueuesANoticeForEveryRecipientAcrossBookingPages() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(snapshot(7L, "PUBLISHED")));

        var firstPage = new java.util.ArrayList<
                NotificationBookingSummaryResponse>();
        for (int i = 0; i < 50; i++) {
            firstPage.add(new NotificationBookingSummaryResponse(
                    UUID.randomUUID(), UUID.randomUUID(), "CONFIRMED"
            ));
        }
        var lastPage = List.of(bookingSummary());

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(List.copyOf(firstPage), 0, 51L));
        when(bookings.confirmedBookingsPage(eventId, 1, 50))
                .thenReturn(recipientsPage(lastPage, 1, 51L));

        processor.process(message());

        verify(notices, times(51)).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }


    private com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse recipientsPage(
            List<NotificationBookingSummaryResponse> content,
            int page,
            long totalElements
    ) {
        int totalPages = (int) (totalElements / 50
                + (totalElements % 50 == 0 ? 0 : 1));

        return new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                content, page, 50, totalElements, totalPages
        );
    }



    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            ints = {0, 49, 50, 51, 100, 150}
    )
    void stopsAtLastDeclaredPage(int totalRecipients) {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(snapshot(7L, "PUBLISHED")));

        var client = mock(
                com.ticketflow.notificationservice.client.BookingNotificationClient.class
        );

        var actualLookup = new BookingNotificationLookup(client);

        var actualProcessor = new EventUpdatedProcessor(
                versions, events, actualLookup, reminders, notices
        );

        int totalPages = (totalRecipients + 49) / 50;
        int expectedRequests = Math.max(1, totalPages);
        var expectedBookingIds = new java.util.ArrayList<UUID>();

        for (int page = 0; page < expectedRequests; page++) {

            int currentSize = Math.min(
                    50, totalRecipients - page * 50
            );

            var entries = new java.util.ArrayList<
                    NotificationBookingSummaryResponse>();

            for (int index = 0; index < currentSize; index++) {
                UUID recipientBookingId = new UUID(
                        0L, (long) totalRecipients * 1000 + expectedBookingIds.size() + 1);
                expectedBookingIds.add(recipientBookingId);
                entries.add(new NotificationBookingSummaryResponse(
                        recipientBookingId,
                        UUID.randomUUID(),
                        "CONFIRMED"
                ));
            }

            when(client.listEventBookings(
                    eventId, "CONFIRMED", page, 50
            )).thenReturn(
                    recipientsPage(entries, page, totalRecipients)
            );
        }

        actualProcessor.process(message());

        for (int page = 0; page < expectedRequests; page++) {
            verify(client).listEventBookings(
                    eventId, "CONFIRMED", page, 50
            );
        }

        verifyNoMoreInteractions(client);

        var capturedRecipients = org.mockito.ArgumentCaptor.forClass(
                EventReminderPlanner.BookingSnapshot.class);
        verify(notices, times(totalRecipients)).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(7L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                capturedRecipients.capture()
        );
        assertEquals(
                expectedBookingIds,
                capturedRecipients.getAllValues().stream()
                        .map(EventReminderPlanner.BookingSnapshot::bookingId)
                        .toList()
        );
    }


    private UUID scheduleNoticeId(long scheduleVersion) {
        return UUID.nameUUIDFromBytes(
                ("ticketflow:event-schedule:"
                        + eventId + ":" + scheduleVersion)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );
    }


    @Test
    void closingDoesNotInvalidateScheduleChange() {
        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        new EventNotificationSnapshotResponse(
                                eventId, "CLOSED",
                                newStart, newEnd,
                                1L, "Salle Atlas",
                                8L, 3L
                        )
                ));

        when(versions.advanceSchedule(
                eq(eventId), eq(8L), eq(3L),
                eq(messageId), any(Instant.class)
        )).thenReturn(true);

        when(bookings.confirmedBookingsPage(eventId, 0, 50))
                .thenReturn(recipientsPage(
                        List.of(bookingSummary()), 0, 1L
                ));

        processor.process(message());

        verify(notices).enqueueScheduleUpdated(
                eq(scheduleNoticeId(3L)),
                eq(8L),
                eq(3L),
                any(EventChangePlanner.EventSnapshot.class),
                any(EventReminderPlanner.BookingSnapshot.class)
        );
    }

}
