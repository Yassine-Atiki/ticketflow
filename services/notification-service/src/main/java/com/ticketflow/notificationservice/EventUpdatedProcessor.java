package com.ticketflow.notificationservice;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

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
        long messageEventVersion = message.payload().eventVersion();
        long messageScheduleVersion = message.payload().scheduleVersion();

        Instant now = Instant.now();

        var snapshot = events.findSnapshot(eventId)
                .orElseThrow(() -> new IllegalStateException(
                        "Event snapshot unavailable"
                ));

        if (!eventId.equals(snapshot.eventId())) {
            throw new IllegalStateException("Event identity mismatch");
        }

        if (!snapshot.hasValidVersion()
                || !snapshot.hasValidScheduleVersion()) {
            throw new IllegalStateException(
                    "Event snapshot version missing"
            );
        }

        if (snapshot.eventVersion() < messageEventVersion
                || snapshot.scheduleVersion() < messageScheduleVersion) {
            throw new IllegalStateException(
                    "Event snapshot is older than message"
            );
        }

        if (!"PUBLISHED".equals(snapshot.status())
                && !"CLOSED".equals(snapshot.status())) {
            return;
        }

        if (snapshot.scheduleVersion() == messageScheduleVersion) {
            validateCurrentChanges(message, snapshot);
        }

        long currentEventVersion = snapshot.eventVersion();
        long currentScheduleVersion = snapshot.scheduleVersion();

        if (!versions.advanceSchedule(
                eventId,
                currentEventVersion,
                currentScheduleVersion,
                message.eventId(),
                now
        )) {
            return;
        }

        reminders.reschedulePendingForEvent(
                eventId,
                snapshot.startDate(),
                now
        );

        var current = new EventChangePlanner.EventSnapshot(
                eventId,
                snapshot.startDate(),
                snapshot.endDate(),
                new EventChangePlanner.VenueSnapshot(
                        snapshot.venueId(),
                        snapshot.venueName()
                ),
                snapshot.status()
        );

        UUID changeId = UUID.nameUUIDFromBytes(
                ("ticketflow:event-schedule:"
                        + eventId
                        + ":"
                        + currentScheduleVersion)
                        .getBytes(StandardCharsets.UTF_8)
        );

        int page = 0;
        int size = 50;

        while (true) {

            var recipients = bookings.confirmedBookingsPage(
                    eventId,
                    page,
                    size
            );

            for (var recipient : recipients.content()) {

                var booking = new EventReminderPlanner.BookingSnapshot(
                        recipient.bookingId(),
                        recipient.customerId(),
                        eventId,
                        recipient.status()
                );

                notices.enqueueScheduleUpdated(
                        changeId,
                        currentEventVersion,
                        currentScheduleVersion,
                        current,
                        booking
                );
            }

            if ((long) page + 1 >= recipients.totalPages()) {
                break;
            }

            page++;
        }
    }

    private void validateCurrentChanges(
            EventUpdatedEvent message,
            com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse snapshot
    ) {
        var changes = message.payload().changes();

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
    }
}
