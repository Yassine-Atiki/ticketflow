package com.ticketflow.notificationservice;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "notification.changes.enabled",
        havingValue = "true"
)
public class EventChangeContextLookup
        implements EventChangeNoticeWorker.ContextLookup {

    private final EventChangeNoticeRepository notices;
    private final BookingNotificationLookup bookings;
    private final EventNotificationLookup events;
    private final CustomerRecipientLookup customers;

    public EventChangeContextLookup(
            EventChangeNoticeRepository notices,
            BookingNotificationLookup bookings,
            EventNotificationLookup events,
            CustomerRecipientLookup customers
    ) {
        this.notices = notices;
        this.bookings = bookings;
        this.events = events;
        this.customers = customers;
    }

    @Override
    public EventChangeNoticeWorker.Recipient resolve(
            UUID changeId,
            UUID bookingId,
            UUID customerId,
            UUID eventId
    ) {

        var metadata = notices.findMetadata(
                changeId,
                bookingId
        ).orElseThrow(() -> new IllegalStateException(
                "Missing event change metadata"
        ));

        if (!"UPDATED".equals(metadata.type())) {
            throw new IllegalStateException(
                    "Unsupported event change type"
            );
        }

        if (metadata.eventVersion() == null
                || metadata.eventVersion() < 0) {
            throw new IllegalStateException(
                    "Missing event change version"
            );
        }

        var bookingResult = bookings.findSnapshot(bookingId);

        if (bookingResult.isEmpty()) {
            return skipped();
        }

        var booking = bookingResult.orElseThrow();

        if (!bookingId.equals(booking.bookingId())
                || !customerId.equals(booking.customerId())
                || !eventId.equals(booking.eventId())) {

            throw new IllegalStateException(
                    "Booking identity mismatch"
            );
        }

        if (!booking.confirmedBooking()) {
            return skipped();
        }

        var event = events.findSnapshot(eventId)
                .orElseThrow(() -> new IllegalStateException(
                        "Event snapshot unavailable"
                ));

        if (!"PUBLISHED".equals(event.status())
                && !"CLOSED".equals(event.status())) {
            return skipped();
        }

        if (!event.hasValidVersion()) {
            throw new IllegalStateException(
                    "Missing event snapshot version"
            );
        }

        long currentVersion = event.eventVersion();
        long noticeVersion = metadata.eventVersion();

        if (currentVersion > noticeVersion) {
            return skipped();
        }

        if (currentVersion < noticeVersion) {
            throw new IllegalStateException(
                    "Event snapshot is older than notification"
            );
        }

        var recipientResult =
                customers.findRecipient(customerId);

        if (recipientResult.isEmpty()) {
            return skipped();
        }

        var recipient = recipientResult.orElseThrow();

        if (!Boolean.TRUE.equals(
                recipient.eventChangesEnabled()
        )) {
            return skipped();
        }

        return new EventChangeNoticeWorker.Recipient(
                recipient.email(),
                true,
                true
        );
    }

    private EventChangeNoticeWorker.Recipient skipped() {
        return new EventChangeNoticeWorker.Recipient(
                null,
                false,
                false
        );
    }
}