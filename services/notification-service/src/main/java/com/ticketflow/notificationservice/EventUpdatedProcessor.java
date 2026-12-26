package com.ticketflow.notificationservice;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(
        name = "notification.event-updated.enabled",
        havingValue = "true"
)
public class EventUpdatedProcessor {

    private final EventChangeVersionRepository versions;
    private final EventNotificationLookup events;
    private final BookingNotificationLookup bookings;
    private final EventReminderRepository reminders;
    private final EventChangeNoticeRepository notices;

    private final EventChangePlanner planner =
            new EventChangePlanner();

    public EventUpdatedProcessor(
            EventChangeVersionRepository versions,
            EventNotificationLookup events,
            BookingNotificationLookup bookings,
            EventReminderRepository reminders,
            EventChangeNoticeRepository notices
    ) {
        this.versions = versions;
        this.events = events;
        this.bookings = bookings;
        this.reminders = reminders;
        this.notices = notices;
    }

    @Transactional
    public void process(EventUpdatedEvent message) {

        message.validate();

        var eventId = message.aggregateId();
        long version = message.payload().eventVersion();
        Instant now = Instant.now();

        if (!versions.advance(
                eventId,
                version,
                message.eventId(),
                now
        )) {
            return;
        }

        var snapshot = events.findSnapshot(eventId)
                .orElseThrow(() -> new IllegalStateException(
                        "Event snapshot unavailable"
                ));

        if (!snapshot.hasValidVersion()) {
            throw new IllegalStateException(
                    "Event snapshot version missing"
            );
        }

        if (snapshot.eventVersion() < version) {
            throw new IllegalStateException(
                    "Event snapshot is older than message"
            );
        }

        if (!"PUBLISHED".equals(snapshot.status())
                && !"CLOSED".equals(snapshot.status())) {
            return;
        }

        reminders.reschedulePendingForEvent(
                eventId,
                snapshot.startDate(),
                now
        );

        // Ignore obsolete notification content.
        if (snapshot.eventVersion() > version) {
            return;
        }

        var changes = message.payload().changes();

        var currentVenue =
                new EventChangePlanner.VenueSnapshot(
                        snapshot.venueId(),
                        snapshot.venueName()
                );

        var previousVenue = changes.venue() == null
                ? currentVenue
                : new EventChangePlanner.VenueSnapshot(
                        changes.venue().oldValue().id(),
                        changes.venue().oldValue().name()
                );

        if (changes.startDate() != null
                && !snapshot.startDate().equals(
                        changes.startDate().newValue()
                )) {
            throw new IllegalStateException(
                    "Inconsistent start date"
            );
        }

        if (changes.endDate() != null
                && !snapshot.endDate().equals(
                        changes.endDate().newValue()
                )) {
            throw new IllegalStateException(
                    "Inconsistent end date"
            );
        }

        if (changes.venue() != null
                && (!snapshot.venueId().equals(
                        changes.venue().newValue().id()
                ) || !snapshot.venueName().equals(
                        changes.venue().newValue().name()
                ))) {
            throw new IllegalStateException(
                    "Inconsistent venue"
            );
        }

        var previous = new EventChangePlanner.EventSnapshot(
                eventId,
                changes.startDate() == null
                        ? snapshot.startDate()
                        : changes.startDate().oldValue(),
                changes.endDate() == null
                        ? snapshot.endDate()
                        : changes.endDate().oldValue(),
                previousVenue,
                snapshot.status()
        );

        var current = new EventChangePlanner.EventSnapshot(
                eventId,
                snapshot.startDate(),
                snapshot.endDate(),
                currentVenue,
                snapshot.status()
        );

        var change = planner.detect(previous, current);

        if (change.isEmpty()) {
            return;
        }

        int page = 0;
        int size = 50;

        while (true) {

            var recipients = bookings.confirmedBookingsPage(
                    eventId,
                    page,
                    size
            );

            for (var recipient : recipients.content()) {

                var booking =
                        new EventReminderPlanner.BookingSnapshot(
                                recipient.bookingId(),
                                recipient.customerId(),
                                eventId,
                                recipient.status()
                        );

                notices.enqueueUpdated(
                        message.eventId(),
                        version,
                        change.orElseThrow(),
                        booking
                );
            }

            if ((long) page + 1 >= recipients.totalPages()) {
                break;
            }

            page++;
        }
    }
}