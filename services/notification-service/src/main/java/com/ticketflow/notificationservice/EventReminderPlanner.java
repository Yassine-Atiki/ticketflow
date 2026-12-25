package com.ticketflow.notificationservice;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class EventReminderPlanner {

    public Optional<Reminder> plan(
            BookingSnapshot booking,
            EventSnapshot event,
            Instant now,
            Duration leadTime
    ) {
        return plan(booking, event, now, now, leadTime);
    }

    public Optional<Reminder> plan(
            BookingSnapshot booking,
            EventSnapshot event,
            Instant confirmedAt,
            Instant now,
            Duration leadTime
    ) {

        Objects.requireNonNull(confirmedAt);
        Objects.requireNonNull(now);
        Objects.requireNonNull(leadTime);

        if (leadTime.isNegative() || leadTime.isZero()) {
            throw new IllegalArgumentException(
                    "Reminder lead time must be positive"
            );
        }

        if (!eligible(booking, event, now)) {
            return Optional.empty();
        }

        Instant dueAt = event.startDate().minus(leadTime);

        // Une réservation confirmée moins de 24 h avant
        // l'événement ne reçoit pas de rappel.
        if (confirmedAt.isAfter(dueAt)) {
            return Optional.empty();
        }

        return Optional.of(new Reminder(
                booking.bookingId(),
                booking.customerId(),
                event.eventId(),
                event.startDate(),
                dueAt
        ));
    }

    public boolean canDeliver(
            Reminder reminder,
            BookingSnapshot booking,
            EventSnapshot event,
            boolean remindersEnabled,
            Instant now
    ) {

        return remindersEnabled
                && eligible(booking, event, now)
                && reminder.bookingId().equals(booking.bookingId())
                && reminder.customerId().equals(booking.customerId())
                && reminder.eventId().equals(event.eventId())
                && reminder.eventStart().equals(event.startDate())
                && !now.isBefore(reminder.dueAt());
    }

    private boolean eligible(
            BookingSnapshot booking,
            EventSnapshot event,
            Instant now
    ) {

        return booking.eventId().equals(event.eventId())
                && "CONFIRMED".equals(booking.status())
                && ("PUBLISHED".equals(event.status()) || "CLOSED".equals(event.status()))
                && now.isBefore(event.startDate());
    }

    public record BookingSnapshot(
            UUID bookingId,
            UUID customerId,
            UUID eventId,
            String status
    ) {
        public BookingSnapshot {
            Objects.requireNonNull(bookingId);
            Objects.requireNonNull(customerId);
            Objects.requireNonNull(eventId);
            Objects.requireNonNull(status);
        }
    }

    public record EventSnapshot(
            UUID eventId,
            Instant startDate,
            String status
    ) {
        public EventSnapshot {
            Objects.requireNonNull(eventId);
            Objects.requireNonNull(startDate);
            Objects.requireNonNull(status);
        }
    }

    public record Reminder(
            UUID bookingId,
            UUID customerId,
            UUID eventId,
            Instant eventStart,
            Instant dueAt
    ) {}
}