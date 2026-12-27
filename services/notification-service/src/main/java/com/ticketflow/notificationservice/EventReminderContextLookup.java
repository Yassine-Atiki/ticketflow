package com.ticketflow.notificationservice;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

final class EventReminderContextLookup
        implements EventReminderWorker.ContextLookup {

    private final BookingNotificationLookup bookings;
    private final EventNotificationLookup events;
    private final RecipientLookup recipients;
    private final Clock clock;

    EventReminderContextLookup(
            BookingNotificationLookup bookings,
            EventNotificationLookup events,
            RecipientLookup recipients,
            Clock clock
    ) {
        this.bookings = bookings;
        this.events = events;
        this.recipients = recipients;
        this.clock = clock;
    }

    @Override
    public EventReminderWorker.Context resolve(
            EventReminderPlanner.Reminder reminder
    ) {

        var booking = bookings.findSnapshot(reminder.bookingId())
                .orElseThrow(NotEligibleException::new);

        if (!reminder.bookingId().equals(booking.bookingId())
                || !reminder.customerId().equals(booking.customerId())
                || !reminder.eventId().equals(booking.eventId())) {

            throw new IllegalStateException(
                    "Reminder booking identity mismatch"
            );
        }

        if (!"CONFIRMED".equals(booking.status())) {
            throw new NotEligibleException();
        }

        var event = events.findSnapshot(booking.eventId())
                .orElseThrow(NotEligibleException::new);

        if (!booking.eventId().equals(event.eventId())) {
            throw new IllegalStateException(
                    "Reminder event identity mismatch"
            );
        }

        if (!("PUBLISHED".equals(event.status()) || "CLOSED".equals(event.status()))
                || !clock.instant().isBefore(event.startDate())) {

            throw new NotEligibleException();
        }

        if (!reminder.eventStart().equals(event.startDate())) {
            throw new EventDateChangedException();
        }

        var recipient = recipients.findByCustomerId(
                booking.customerId()
        ).orElseThrow(NotEligibleException::new);

        if (recipient.remindersEnabled() == null) {
            throw new IllegalStateException(
                    "Reminder preference is missing"
            );
        }

        if (recipient.notificationChannel() == null) {
            throw new IllegalStateException("Notification channel is missing");
        }

        boolean enabled = recipient.remindersEnabled()
                && recipient.notificationChannel() == NotificationChannel.EMAIL;

        if (enabled && (recipient.email() == null
                || recipient.email().isBlank())) {
            throw new IllegalStateException(
                    "Reminder recipient email is missing"
            );
        }

        return new EventReminderWorker.Context(
                new EventReminderPlanner.BookingSnapshot(
                        booking.bookingId(),
                        booking.customerId(),
                        booking.eventId(),
                        booking.status()
                ),
                new EventReminderPlanner.EventSnapshot(
                        event.eventId(),
                        event.startDate(),
                        event.status()
                ),
                enabled ? recipient.email() : null,
                enabled
        );
    }

    @FunctionalInterface
    interface RecipientLookup {

        Optional<Recipient> findByCustomerId(UUID customerId);
    }

    record Recipient(
            String email,
            Boolean remindersEnabled,
            NotificationChannel notificationChannel
    ) {}

    static final class NotEligibleException
            extends RuntimeException {}

    static final class EventDateChangedException
            extends RuntimeException {}
}