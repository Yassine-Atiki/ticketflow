package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventChangeContextLookupTest {

    private final UUID changeId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private EventChangeNoticeRepository notices;
    private BookingNotificationLookup bookings;
    private EventNotificationLookup events;
    private CustomerRecipientLookup customers;
    private EventChangeContextLookup lookup;

    @BeforeEach
    void setUp() {

        notices = mock(EventChangeNoticeRepository.class);
        bookings = mock(BookingNotificationLookup.class);
        events = mock(EventNotificationLookup.class);
        customers = mock(CustomerRecipientLookup.class);

        lookup = new EventChangeContextLookup(
                notices, bookings, events, customers
        );

        when(notices.findMetadata(changeId, bookingId))
                .thenReturn(Optional.of(
                        new EventChangeNoticeRepository.NoticeMetadata(
                                "UPDATED", 7L
                        )
                ));

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(
                        new BookingNotificationSnapshotResponse(
                                bookingId, customerId,
                                eventId, "CONFIRMED"
                        )
                ));

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "PUBLISHED")
                ));

        when(customers.findRecipient(customerId))
                .thenReturn(Optional.of(
                        new CustomerRecipientResponse(
                                "customer@example.com",
                                true, true, true, "EMAIL"
                        )
                ));
    }

    private EventNotificationSnapshotResponse snapshot(
            Long version, String status
    ) {
        return new EventNotificationSnapshotResponse(
                eventId,
                status,
                Instant.parse("2027-02-11T19:00:00Z"),
                Instant.parse("2027-02-11T21:30:00Z"),
                1L,
                "Salle Atlas",
                version
        );
    }

    private EventChangeNoticeWorker.Recipient resolve() {
        return lookup.resolve(
                changeId, bookingId, customerId, eventId
        );
    }

    @Test
    void currentVersionAllowsDelivery() {

        var recipient = resolve();

        assertTrue(recipient.stillApplicable());
        assertTrue(recipient.changesEnabled());
        assertEquals(
                "customer@example.com",
                recipient.email()
        );
    }

    @Test
    void obsoleteNotificationIsSkipped() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(8L, "PUBLISHED")
                ));

        assertFalse(resolve().stillApplicable());

        verifyNoInteractions(customers);
    }

    @Test
    void olderSnapshotRequiresRetry() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(6L, "PUBLISHED")
                ));

        assertThrows(
                IllegalStateException.class,
                this::resolve
        );
    }

    @Test
    void missingVersionRequiresRetry() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(null, "PUBLISHED")
                ));

        assertThrows(
                IllegalStateException.class,
                this::resolve
        );
    }

    @Test
    void cancelledBookingIsSkipped() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(
                        new BookingNotificationSnapshotResponse(
                                bookingId, customerId,
                                eventId, "CANCELLED"
                        )
                ));

        assertFalse(resolve().stillApplicable());

        verifyNoInteractions(events, customers);
    }

    @Test
    void cancellationPendingIsSkipped() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "CANCELLATION_PENDING")
                ));

        assertFalse(resolve().stillApplicable());
    }

    @Test
    void disabledPreferencePreventsDelivery() {

        when(customers.findRecipient(customerId))
                .thenReturn(Optional.of(
                        new CustomerRecipientResponse(
                                "customer@example.com",
                                true, true, false, "EMAIL"
                        )
                ));

        assertFalse(resolve().changesEnabled());
    }

    @Test
    void missingCustomerIsSkipped() {

        when(customers.findRecipient(customerId))
                .thenReturn(Optional.empty());

        assertFalse(resolve().stillApplicable());
    }

    @Test
    void closedEventAllowsDelivery() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        snapshot(7L, "CLOSED")
                ));

        assertTrue(resolve().stillApplicable());
        assertTrue(resolve().changesEnabled());
    }

    @Test
    void telegramChannelPreventsEventUpdateEmail() {
        when(customers.findRecipient(customerId))
                .thenReturn(Optional.of(
                        new CustomerRecipientResponse(
                                "customer@example.com",
                                true, true, true, "TELEGRAM"
                        )
                ));

        var recipient = resolve();

        assertFalse(recipient.changesEnabled());
        assertFalse(recipient.stillApplicable());
        assertNull(recipient.email());
    }

    private void prepareScheduleNotice(Long scheduleVersion) {
        when(notices.findMetadata(changeId, bookingId))
                .thenReturn(Optional.of(
                        new EventChangeNoticeRepository.NoticeMetadata(
                                "UPDATED", 7L, scheduleVersion
                        )
                ));
    }

    private EventNotificationSnapshotResponse scheduleSnapshot(
            Long version, Long scheduleVersion, String status
    ) {
        return new EventNotificationSnapshotResponse(
                eventId,
                status,
                Instant.parse("2027-02-11T19:00:00Z"),
                Instant.parse("2027-02-11T21:30:00Z"),
                1L,
                "Salle Atlas",
                version,
                scheduleVersion
        );
    }

    @Test
    void closingPreservesScheduleNotice() {
        prepareScheduleNotice(3L);

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        scheduleSnapshot(8L, 3L, "CLOSED")
                ));

        var recipient = resolve();

        assertTrue(recipient.stillApplicable());
        assertTrue(recipient.changesEnabled());
        assertEquals("customer@example.com", recipient.email());
    }

    @Test
    void newerPersistedScheduleNoticeSupersedesOldNotice() {
        prepareScheduleNotice(3L);

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        scheduleSnapshot(8L, 4L, "PUBLISHED")
                ));

        when(notices.hasNewerScheduleNotice(eventId, bookingId, 3L))
                .thenReturn(true);

        assertFalse(resolve().stillApplicable());
    }

    @Test
    void newerScheduleWithoutReplacementRequiresRetry() {
        prepareScheduleNotice(3L);

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        scheduleSnapshot(8L, 4L, "PUBLISHED")
                ));

        when(notices.hasNewerScheduleNotice(eventId, bookingId, 3L))
                .thenReturn(false);

        assertThrows(IllegalStateException.class, this::resolve);
    }

    @Test
    void olderScheduleSnapshotRequiresRetry() {
        prepareScheduleNotice(3L);

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        scheduleSnapshot(7L, 2L, "PUBLISHED")
                ));

        assertThrows(IllegalStateException.class, this::resolve);
    }

    @Test
    void missingScheduleVersionRequiresRetry() {
        prepareScheduleNotice(3L);

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        scheduleSnapshot(7L, null, "PUBLISHED")
                ));

        assertThrows(IllegalStateException.class, this::resolve);
    }

}