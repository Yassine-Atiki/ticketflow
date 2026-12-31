package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Internal policy for changes between two authoritative snapshots of the same event. */
public final class EventChangePlanner {
    public Optional<Change> detect(EventSnapshot previous, EventSnapshot current) {
        if (!previous.eventId().equals(current.eventId())) throw new IllegalArgumentException("Different events");
        if (!("PUBLISHED".equals(previous.status()) || "CLOSED".equals(previous.status()))) return Optional.empty();
        if ("CANCELLED".equals(current.status())) {
            return Optional.of(new Change(current.eventId(), Set.of(Kind.CANCELLED), previous, current));
        }
        if (!("PUBLISHED".equals(current.status()) || "CLOSED".equals(current.status()))) return Optional.empty();
        var kinds = EnumSet.noneOf(Kind.class);
        if (!previous.startDate().equals(current.startDate()) || !previous.endDate().equals(current.endDate())) kinds.add(Kind.DATE_CHANGED);
        if (!previous.venue().equals(current.venue())) kinds.add(Kind.VENUE_CHANGED);
        return kinds.isEmpty() ? Optional.empty() : Optional.of(new Change(current.eventId(), Set.copyOf(kinds), previous, current));
    }

    public Optional<BookingConfirmationEmailPreparer.ConfirmationEmail> prepare(Change change,
            EventReminderPlanner.BookingSnapshot booking, String email, boolean changesEnabled) {
        if (!changesEnabled) return Optional.empty();
        var draft = draft(change, booking);
        if (draft.isEmpty()) return Optional.empty();
        if (email == null || email.isBlank()) throw new IllegalStateException("Missing recipient");
        return Optional.of(new BookingConfirmationEmailPreparer.ConfirmationEmail(email, draft.orElseThrow().subject(), draft.orElseThrow().body()));
    }

    public Optional<Draft> draft(Change change, EventReminderPlanner.BookingSnapshot booking) {
        if (!change.eventId().equals(booking.eventId()) || !"CONFIRMED".equals(booking.status())) return Optional.empty();
        String body;
        if (change.kinds().contains(Kind.CANCELLED)) {
            body = "L'événement associé à votre réservation " + booking.bookingId() + " a été annulé.";
        } else {
            var message = new StringBuilder("Votre événement a été modifié.");
            if (change.kinds().contains(Kind.DATE_CHANGED)) {
                message.append(" Nouveaux horaires : ").append(change.current().startDate()).append(" – ").append(change.current().endDate()).append(".");
            }
            if (change.kinds().contains(Kind.VENUE_CHANGED)) message.append(" Nouveau lieu : ").append(change.current().venue().description()).append(".");
            body = message.toString();
        }
        return Optional.of(new Draft("Information importante TicketFlow", body));
    }

    public record Draft(String subject, String body) {}

    public enum Kind { CANCELLED, DATE_CHANGED, VENUE_CHANGED }

    public record VenueSnapshot(Long id, String description) {
        public VenueSnapshot { Objects.requireNonNull(id); Objects.requireNonNull(description); }
    }

    public record EventSnapshot(UUID eventId, Instant startDate, Instant endDate, VenueSnapshot venue, String status) {
        public EventSnapshot {
            Objects.requireNonNull(eventId); Objects.requireNonNull(startDate); Objects.requireNonNull(endDate);
            Objects.requireNonNull(venue); Objects.requireNonNull(status);
            if (!endDate.isAfter(startDate)) throw new IllegalArgumentException("Invalid event dates");
        }
    }

    public record Change(UUID eventId, Set<Kind> kinds, EventSnapshot previous, EventSnapshot current) {}

    public Optional<Draft> draftCurrentSchedule(
            EventSnapshot current,
            EventReminderPlanner.BookingSnapshot booking
    ) {
        if (!current.eventId().equals(booking.eventId())
                || !"CONFIRMED".equals(booking.status())) {
            return Optional.empty();
        }

        if (!"PUBLISHED".equals(current.status())
                && !"CLOSED".equals(current.status())) {
            return Optional.empty();
        }

        String body = "Votre événement a été modifié.\n\n"
                + "Horaires actuels : "
                + current.startDate()
                + " – "
                + current.endDate()
                + "\nLieu actuel : "
                + current.venue().description()
                + "\n\nRéférence de réservation : "
                + booking.bookingId();

        return Optional.of(new Draft(
                "Information importante TicketFlow",
                body
        ));
    }

}
