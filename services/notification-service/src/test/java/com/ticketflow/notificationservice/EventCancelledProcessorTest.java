package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.CancellationRecipientResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EventCancelledProcessorTest {

    private static final UUID EVENT_ID       = UUID.randomUUID();
    private static final UUID CANCELLATION_ID = UUID.randomUUID();
    private static final UUID MESSAGE_ID     = UUID.randomUUID();
    private static final UUID BOOKING_ID_1   = UUID.randomUUID();
    private static final UUID BOOKING_ID_2   = UUID.randomUUID();
    private static final UUID CUSTOMER_ID_1  = UUID.randomUUID();
    private static final UUID CUSTOMER_ID_2  = UUID.randomUUID();

    private EventReminderRepository reminders;
    private CancellationRecipientLookup cancellationLookup;
    private EventChangeNoticeRepository notices;
    private EventCancelledProcessor processor;

    @BeforeEach
    void setUp() {
        reminders         = mock(EventReminderRepository.class);
        cancellationLookup = mock(CancellationRecipientLookup.class);
        notices           = mock(EventChangeNoticeRepository.class);
        processor = new EventCancelledProcessor(reminders, cancellationLookup, notices);
    }

    // -------------------------------------------------------------------------
    // Valid message — nominal paths
    // -------------------------------------------------------------------------

    @Test
    void enqueuesOneNoticePerRecipientAndCancelsReminders() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.found(List.of(
                        new CancellationRecipientResponse(BOOKING_ID_1, CUSTOMER_ID_1),
                        new CancellationRecipientResponse(BOOKING_ID_2, CUSTOMER_ID_2)
                )));

        processor.process(validMessage());

        // Reminders must be cancelled before fetching recipients (order matters)
        var inOrder = inOrder(reminders, cancellationLookup, notices);
        inOrder.verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        inOrder.verify(cancellationLookup).findAll(EVENT_ID, CANCELLATION_ID);
        inOrder.verify(notices).enqueueCancellation(CANCELLATION_ID, BOOKING_ID_1, CUSTOMER_ID_1, EVENT_ID);
        inOrder.verify(notices).enqueueCancellation(CANCELLATION_ID, BOOKING_ID_2, CUSTOMER_ID_2, EVENT_ID);
        verifyNoMoreInteractions(notices);
    }

    @Test
    void cancelsRemindersAndEnqueuesNoticeForSingleRecipient() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.found(List.of(
                        new CancellationRecipientResponse(BOOKING_ID_1, CUSTOMER_ID_1)
                )));

        processor.process(validMessage());

        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        verify(notices).enqueueCancellation(CANCELLATION_ID, BOOKING_ID_1, CUSTOMER_ID_1, EVENT_ID);
        verifyNoMoreInteractions(notices);
    }

    @Test
    void cancelsRemindersWithNoRecipientsWhenListIsEmpty() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.found(List.of()));

        processor.process(validMessage());

        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        verifyNoInteractions(notices);
    }

    // -------------------------------------------------------------------------
    // Idempotence — replay of the same message
    // -------------------------------------------------------------------------

    @Test
    void replayIsHandledByDatabaseIdempotence() {
        // enqueueCancellation returns false for the second insert (ON CONFLICT DO NOTHING)
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.found(List.of(
                        new CancellationRecipientResponse(BOOKING_ID_1, CUSTOMER_ID_1)
                )));
        when(notices.enqueueCancellation(any(), any(), any(), any()))
                .thenReturn(true)   // first call
                .thenReturn(false); // replay

        // First processing
        processor.process(validMessage());
        verify(notices, times(1)).enqueueCancellation(CANCELLATION_ID, BOOKING_ID_1, CUSTOMER_ID_1, EVENT_ID);

        // Reset mocks but keep the same return values
        clearInvocations(reminders, notices);

        // Second processing (replay)
        processor.process(validMessage());
        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class)); // still neutralises
        verify(notices, times(1)).enqueueCancellation(CANCELLATION_ID, BOOKING_ID_1, CUSTOMER_ID_1, EVENT_ID);
    }

    // -------------------------------------------------------------------------
    // Different messages sharing the same cancellationId
    // -------------------------------------------------------------------------

    @Test
    void differentMessageIdWithSameCancellationIdIsIdempotentThanksToNoticeKey() {
        // The notice PK is (cancellationId, bookingId), not (messageId, bookingId).
        // A second Kafka message with the same cancellationId must still be processed
        // safely: enqueueCancellation returns false (conflict) but no exception is thrown.
        UUID messageId2 = UUID.randomUUID();

        var message1 = validMessage();
        var message2 = new EventCancelledEvent(
                messageId2, EVENT_ID, "EventCancelled",
                Instant.now(), "corr-2", 1,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );

        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.found(List.of(
                        new CancellationRecipientResponse(BOOKING_ID_1, CUSTOMER_ID_1)
                )));

        processor.process(message1);
        processor.process(message2);

        // Both calls attempt to enqueue; the second will conflict in real DB
        verify(notices, times(2))
                .enqueueCancellation(CANCELLATION_ID, BOOKING_ID_1, CUSTOMER_ID_1, EVENT_ID);
    }

    // -------------------------------------------------------------------------
    // Booking Service outcomes
    // -------------------------------------------------------------------------

    @Test
    void throwsRetryableExceptionWhenCancellationNotFoundInBooking() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.notFound());

        assertThrows(
                IllegalStateException.class,
                () -> processor.process(validMessage())
        );

        // Reminders are still cancelled before the failed lookup
        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        verifyNoInteractions(notices);
    }

    @Test
    void throwsCancellationStillPendingWhenBookingReturns409() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenReturn(CancellationRecipientLookup.Result.pending());

        assertThrows(
                EventCancelledProcessor.CancellationStillPendingException.class,
                () -> processor.process(validMessage())
        );

        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        verifyNoInteractions(notices);
    }

    @Test
    void propagatesTransientBookingFailureAsRetryable() {
        when(cancellationLookup.findAll(EVENT_ID, CANCELLATION_ID))
                .thenThrow(new IllegalStateException("Cancellation recipients lookup failed"));

        assertThrows(
                IllegalStateException.class,
                () -> processor.process(validMessage())
        );

        verify(reminders).cancelPendingForEvent(eq(EVENT_ID), any(Instant.class));
        verifyNoInteractions(notices);
    }

    // -------------------------------------------------------------------------
    // Input validation — non-retryable (IllegalArgumentException → DLT)
    // -------------------------------------------------------------------------

    @Test
    void rejectsNullMessage() {
        assertThrows(NullPointerException.class, () -> processor.process(null));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithWrongEventType() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, EVENT_ID, "EventUpdated",
                Instant.now(), "corr", 1,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithWrongStatus() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, EVENT_ID, "EventCancelled",
                Instant.now(), "corr", 1,
                new EventCancelledEvent.Payload("PUBLISHED", CANCELLATION_ID)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithMissingCancellationId() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, EVENT_ID, "EventCancelled",
                Instant.now(), "corr", 1,
                new EventCancelledEvent.Payload("CANCELLED", null)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithWrongSchemaVersion() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, EVENT_ID, "EventCancelled",
                Instant.now(), "corr", 2,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithBlankCorrelationId() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, EVENT_ID, "EventCancelled",
                Instant.now(), "   ", 1,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    @Test
    void rejectsMessageWithNullAggregateId() {
        var msg = new EventCancelledEvent(
                MESSAGE_ID, null, "EventCancelled",
                Instant.now(), "corr", 1,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );
        assertThrows(IllegalArgumentException.class, () -> processor.process(msg));
        verifyNoInteractions(reminders, cancellationLookup, notices);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static EventCancelledEvent validMessage() {
        return new EventCancelledEvent(
                MESSAGE_ID,
                EVENT_ID,
                "EventCancelled",
                Instant.parse("2027-05-01T12:00:00Z"),
                "corr-" + CANCELLATION_ID,
                1,
                new EventCancelledEvent.Payload("CANCELLED", CANCELLATION_ID)
        );
    }
}
