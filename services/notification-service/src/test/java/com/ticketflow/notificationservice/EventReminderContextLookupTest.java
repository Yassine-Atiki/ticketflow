package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class EventReminderContextLookupTest {

    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private final Instant start =
            Instant.parse("2027-02-10T18:00:00Z");

    private final Instant due =
            start.minus(Duration.ofHours(24));

    private BookingNotificationLookup bookings;
    private EventNotificationLookup events;
    private EventReminderContextLookup.RecipientLookup recipients;
    private EventReminderContextLookup lookup;

    @BeforeEach
    void setup() {

        bookings = mock(BookingNotificationLookup.class);
        events = mock(EventNotificationLookup.class);
        recipients = mock(
                EventReminderContextLookup.RecipientLookup.class
        );

        lookup = new EventReminderContextLookup(
                bookings,
                events,
                recipients,
                Clock.fixed(due, ZoneOffset.UTC)
        );

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(booking("CONFIRMED")));

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(event("PUBLISHED", start)));
    }

    @Test
    void resolvesEligibleRecipient() {

        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.of(
                        new EventReminderContextLookup.Recipient(
                                "client@example.test", true, NotificationChannel.EMAIL
                        )
                ));

        var context = lookup.resolve(reminder());

        assertThat(context.email()).isEqualTo("client@example.test");
        assertThat(context.remindersEnabled()).isTrue();
        assertThat(context.booking().bookingId()).isEqualTo(bookingId);
        assertThat(context.event().eventId()).isEqualTo(eventId);
    }

    @Test
    void respectsDisabledPreference() {

        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.of(
                        new EventReminderContextLookup.Recipient(
                                "client@example.test", false, NotificationChannel.EMAIL
                        )
                ));

        var context = lookup.resolve(reminder());

        assertThat(context.remindersEnabled()).isFalse();
        assertThat(context.email()).isNull();
    }

    @Test
    void rejectsMissingPreference() {

        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.of(
                        new EventReminderContextLookup.Recipient(
                                "client@example.test", null, NotificationChannel.EMAIL
                        )
                ));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsMissingEmailWhenPreferenceEnabled() {

        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.of(
                        new EventReminderContextLookup.Recipient(
                                null, true, NotificationChannel.EMAIL
                        )
                ));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void skipsUnknownRecipient() {

        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(
                        EventReminderContextLookup.NotEligibleException.class
                );
    }

    @Test
    void skipsUnknownBooking() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(
                        EventReminderContextLookup.NotEligibleException.class
                );

        verifyNoInteractions(events, recipients);
    }

    @Test
    void skipsCancelledBooking() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(booking("CANCELLED")));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(
                        EventReminderContextLookup.NotEligibleException.class
                );

        verifyNoInteractions(events, recipients);
    }

    @Test
    void skipsCancelledEvent() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(event("CANCELLED", start)));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(
                        EventReminderContextLookup.NotEligibleException.class
                );

        verifyNoInteractions(recipients);
    }

    @Test
    void detectsChangedEventDateBeforeFetchingRecipient() {

        when(events.findSnapshot(eventId))
                .thenReturn(Optional.of(
                        event(
                                "PUBLISHED",
                                start.plus(Duration.ofDays(1))
                        )
                ));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(
                        EventReminderContextLookup.EventDateChangedException.class
                );

        verifyNoInteractions(recipients);
    }

    @Test
    void rejectsMismatchedCustomerIdentity() {

        when(bookings.findSnapshot(bookingId))
                .thenReturn(Optional.of(
                        new BookingNotificationSnapshotResponse(
                                bookingId,
                                UUID.randomUUID(),
                                eventId,
                                "CONFIRMED"
                        )
                ));

        assertThatThrownBy(() -> lookup.resolve(reminder()))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(events, recipients);
    }

    private EventReminderPlanner.Reminder reminder() {

        return new EventReminderPlanner.Reminder(
                bookingId, customerId, eventId, start, due
        );
    }

    private BookingNotificationSnapshotResponse booking(String status) {

        return new BookingNotificationSnapshotResponse(
                bookingId, customerId, eventId, status
        );
    }

    private EventNotificationSnapshotResponse event(
            String status, Instant date
    ) {

        return new EventNotificationSnapshotResponse(
                eventId,
                status,
                date,
                date.plus(Duration.ofHours(2)),
                1L,
                "Salle TicketFlow"
        );
    }

    @Test
    void telegramChannelPreventsReminderEmail() {
        when(recipients.findByCustomerId(customerId))
                .thenReturn(Optional.of(
                        new EventReminderContextLookup.Recipient(
                                "client@example.test",
                                true,
                                NotificationChannel.TELEGRAM
                        )
                ));

        var context = lookup.resolve(reminder());

        assertThat(context.remindersEnabled()).isFalse();
        assertThat(context.email()).isNull();
    }
}