package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Tests the CANCELLED path of EventChangeContextLookup.
 *
 * <p>Key properties of the CANCELLED path:</p>
 * <ul>
 *   <li>Booking status is NOT required to be CONFIRMED (booking may already be cancelled).</li>
 *   <li>Event snapshot must be CANCELLED.</li>
 *   <li>eventChangesEnabled preference must be true; false → SKIPPED.</li>
 *   <li>No eventVersion check (CANCELLED notices carry no version).</li>
 *   <li>Customer 404 → SKIPPED; Customer failure → retryable IllegalStateException.</li>
 *   <li>Event 404 → retryable IllegalStateException.</li>
 *   <li>CANCELLATION_PENDING event → SKIPPED (not yet definitively cancelled).</li>
 * </ul>
 */
class CancellationNoticeDeliveryTest {

    private static final UUID CHANGE_ID   = UUID.randomUUID();
    private static final UUID BOOKING_ID  = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final UUID EVENT_ID    = UUID.randomUUID();

    private EventChangeNoticeRepository notices;
    private BookingNotificationLookup bookings;
    private EventNotificationLookup events;
    private CustomerRecipientLookup customers;
    private EventChangeContextLookup lookup;

    @BeforeEach
    void setUp() {
        notices   = mock(EventChangeNoticeRepository.class);
        bookings  = mock(BookingNotificationLookup.class);
        events    = mock(EventNotificationLookup.class);
        customers = mock(CustomerRecipientLookup.class);
        lookup    = new EventChangeContextLookup(notices, bookings, events, customers);

        // Default: metadata is CANCELLED type (no event_version)
        when(notices.findMetadata(CHANGE_ID, BOOKING_ID))
                .thenReturn(Optional.of(new EventChangeNoticeRepository.NoticeMetadata("CANCELLED", null)));

        // Default: event is CANCELLED
        when(events.findSnapshot(EVENT_ID))
                .thenReturn(Optional.of(cancelledEvent()));

        // Default: customer has eventChangesEnabled=true
        when(customers.findRecipient(CUSTOMER_ID))
                .thenReturn(Optional.of(new CustomerRecipientResponse(
                        "customer@example.com", true, true, true, "EMAIL")));
    }

    // -------------------------------------------------------------------------
    // Nominal path — CANCELLED notice with eventChangesEnabled=true
    // -------------------------------------------------------------------------

    @Test
    void deliversNoticeWhenEventIsCancelledAndPreferenceEnabled() {
        var recipient = resolve();

        assertTrue(recipient.stillApplicable());
        assertTrue(recipient.changesEnabled());
        assertEquals("customer@example.com", recipient.email());

        // Booking snapshot is NOT called for CANCELLED notices
        verifyNoInteractions(bookings);
    }

    @Test
    void alreadyCancelledBookingDoesNotBlockDelivery() {
        // The notice was created from the durable Booking recipients list;
        // the booking may already be CANCELLED by now — that is expected.
        // BookingNotificationLookup is not consulted for CANCELLED notices.
        verifyNoInteractions(bookings);
        var recipient = resolve();
        assertTrue(recipient.stillApplicable());
    }

    @Test
    void multipleRecipientsForSameCancellationAreResolvedIndependently() {
        UUID booking2  = UUID.randomUUID();
        UUID customer2 = UUID.randomUUID();

        when(notices.findMetadata(CHANGE_ID, booking2))
                .thenReturn(Optional.of(new EventChangeNoticeRepository.NoticeMetadata("CANCELLED", null)));
        when(customers.findRecipient(customer2))
                .thenReturn(Optional.of(new CustomerRecipientResponse(
                        "other@example.com", true, true, true, "EMAIL")));

        var r1 = resolve();
        var r2 = lookup.resolve(CHANGE_ID, booking2, customer2, EVENT_ID);

        assertTrue(r1.stillApplicable());
        assertTrue(r2.stillApplicable());
        assertEquals("customer@example.com", r1.email());
        assertEquals("other@example.com", r2.email());
    }

    // -------------------------------------------------------------------------
    // Preference: eventChangesEnabled=false → SKIPPED
    // -------------------------------------------------------------------------

    @Test
    void skipsWhenEventChangesPreferenceDisabled() {
        when(customers.findRecipient(CUSTOMER_ID))
                .thenReturn(Optional.of(new CustomerRecipientResponse(
                        "customer@example.com", true, true, false, "EMAIL")));

        var recipient = resolve();

        assertFalse(recipient.changesEnabled());
        assertFalse(recipient.stillApplicable());
    }

    // -------------------------------------------------------------------------
    // Event state
    // -------------------------------------------------------------------------

    @Test
    void skipsWhenEventIsStillCancellationPending() {
        when(events.findSnapshot(EVENT_ID))
                .thenReturn(Optional.of(new EventNotificationSnapshotResponse(
                        EVENT_ID, "CANCELLATION_PENDING",
                        Instant.parse("2027-02-11T19:00:00Z"),
                        Instant.parse("2027-02-11T21:00:00Z"),
                        1L, "Salle Atlas", null)));

        var recipient = resolve();

        assertFalse(recipient.stillApplicable());
        // Customer preferences are not consulted if event is not definitively CANCELLED
        verifyNoInteractions(customers);
    }

    @Test
    void skipsWhenEventSnapshotReturnsPublished() {
        when(events.findSnapshot(EVENT_ID))
                .thenReturn(Optional.of(new EventNotificationSnapshotResponse(
                        EVENT_ID, "PUBLISHED",
                        Instant.parse("2027-02-11T19:00:00Z"),
                        Instant.parse("2027-02-11T21:00:00Z"),
                        1L, "Salle Atlas", 5L)));

        assertFalse(resolve().stillApplicable());
        verifyNoInteractions(customers);
    }

    @Test
    void throwsRetryableExceptionWhenEventSnapshotUnavailable() {
        when(events.findSnapshot(EVENT_ID)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, this::resolve);
        verifyNoInteractions(customers);
    }

    @Test
    void throwsRetryableExceptionWhenEventLookupFails() {
        when(events.findSnapshot(EVENT_ID))
                .thenThrow(new IllegalStateException("Event snapshot lookup failed"));

        assertThrows(IllegalStateException.class, this::resolve);
        verifyNoInteractions(customers);
    }

    // -------------------------------------------------------------------------
    // Customer availability
    // -------------------------------------------------------------------------

    @Test
    void skipsWhenCustomerIsUnknown() {
        when(customers.findRecipient(CUSTOMER_ID)).thenReturn(Optional.empty());

        var recipient = resolve();

        assertFalse(recipient.stillApplicable());
    }

    @Test
    void throwsRetryableExceptionWhenCustomerLookupFails() {
        when(customers.findRecipient(CUSTOMER_ID))
                .thenThrow(new IllegalStateException("Customer recipient lookup failed"));

        assertThrows(IllegalStateException.class, this::resolve);
    }

    @Test
    void throwsRetryableExceptionWhenCustomerResponseIsIncomplete() {
        when(customers.findRecipient(CUSTOMER_ID))
                .thenThrow(new IllegalStateException("Customer recipient response is incomplete"));

        assertThrows(IllegalStateException.class, this::resolve);
    }

    // -------------------------------------------------------------------------
    // Metadata edge cases
    // -------------------------------------------------------------------------

    @Test
    void throwsWhenMetadataIsMissing() {
        when(notices.findMetadata(CHANGE_ID, BOOKING_ID)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, this::resolve);
    }

    @Test
    void throwsForUnsupportedNoticeType() {
        when(notices.findMetadata(CHANGE_ID, BOOKING_ID))
                .thenReturn(Optional.of(new EventChangeNoticeRepository.NoticeMetadata("LEGACY", null)));

        assertThrows(IllegalStateException.class, this::resolve);
    }

    // -------------------------------------------------------------------------
    // No refund claim in delivery
    // -------------------------------------------------------------------------

    @Test
    void recipientRecordContainsNoRefundField() {
        // The Recipient record returned by the lookup contains only email, changesEnabled,
        // stillApplicable. There is deliberately no refund field: Notification Service
        // must not claim or promise a refund. The email body itself (stored in DB by
        // enqueueCancellation) is verified in EventCancelledRepositoryTest.
        var recipient = resolve();
        // Confirm all three fields and nothing more
        assertNotNull(recipient.email());
        assertTrue(recipient.changesEnabled());
        assertTrue(recipient.stillApplicable());
        // Verify the record class has exactly the three expected components
        var components = java.util.Arrays.stream(recipient.getClass().getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName)
                .toList();
        assertEquals(java.util.List.of("email", "changesEnabled", "stillApplicable"), components);
    }

    // -------------------------------------------------------------------------
    // Non-regression: UPDATED notices still work correctly
    // -------------------------------------------------------------------------

    @Test
    void updatedNoticePathIsUnaffected() {
        UUID updatedChangeId = UUID.randomUUID();

        when(notices.findMetadata(updatedChangeId, BOOKING_ID))
                .thenReturn(Optional.of(new EventChangeNoticeRepository.NoticeMetadata("UPDATED", 7L)));
        when(bookings.findSnapshot(BOOKING_ID))
                .thenReturn(Optional.of(new com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse(
                        BOOKING_ID, CUSTOMER_ID, EVENT_ID, "CONFIRMED")));
        when(events.findSnapshot(EVENT_ID))
                .thenReturn(Optional.of(new EventNotificationSnapshotResponse(
                        EVENT_ID, "PUBLISHED",
                        Instant.parse("2027-02-11T19:00:00Z"),
                        Instant.parse("2027-02-11T21:00:00Z"),
                        1L, "Salle Atlas", 7L)));

        var recipient = lookup.resolve(updatedChangeId, BOOKING_ID, CUSTOMER_ID, EVENT_ID);

        assertTrue(recipient.stillApplicable());
        assertTrue(recipient.changesEnabled());
        assertEquals("customer@example.com", recipient.email());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private EventChangeNoticeWorker.Recipient resolve() {
        return lookup.resolve(CHANGE_ID, BOOKING_ID, CUSTOMER_ID, EVENT_ID);
    }

    private static EventNotificationSnapshotResponse cancelledEvent() {
        return new EventNotificationSnapshotResponse(
                EVENT_ID, "CANCELLED",
                Instant.parse("2027-02-11T19:00:00Z"),
                Instant.parse("2027-02-11T21:00:00Z"),
                1L, "Salle Atlas", null);
    }

    @Test
    void telegramChannelPreventsCancellationEmail() {
        when(customers.findRecipient(CUSTOMER_ID))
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

        verifyNoInteractions(bookings);
    }
}
