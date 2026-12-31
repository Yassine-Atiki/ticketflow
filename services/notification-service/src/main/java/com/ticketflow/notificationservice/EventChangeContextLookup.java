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

        return switch (metadata.type()) {
            case "UPDATED"   -> resolveUpdated(metadata, changeId, bookingId, customerId, eventId);
            case "CANCELLED" -> resolveCancelled(bookingId, customerId, eventId);
            default          -> throw new IllegalStateException(
                    "Unsupported event change type: " + metadata.type());
        };
    }

    // -------------------------------------------------------------------------
    // UPDATED path — requires CONFIRMED booking, version-consistent snapshot
    // -------------------------------------------------------------------------

    private EventChangeNoticeWorker.Recipient resolveUpdated(
            EventChangeNoticeRepository.NoticeMetadata metadata,
            UUID changeId, UUID bookingId, UUID customerId, UUID eventId
    ) {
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

        if (currentVersion < noticeVersion) {
            throw new IllegalStateException(
                    "Event snapshot is older than notification"
            );
        }

        if (metadata.scheduleVersion() == null) {
            // Legacy notice: retain the historical version policy.
            if (currentVersion > noticeVersion) {
                return skipped();
            }
        } else {
            if (!event.hasValidScheduleVersion()
                    || metadata.scheduleVersion() < 0) {
                throw new IllegalStateException(
                        "Missing schedule version"
                );
            }

            long currentSchedule = event.scheduleVersion();
            long noticeSchedule = metadata.scheduleVersion();

            if (currentSchedule < noticeSchedule) {
                throw new IllegalStateException(
                        "Event schedule is older than notification"
                );
            }

            if (currentSchedule > noticeSchedule) {
                if (notices.hasNewerScheduleNotice(
                        eventId, bookingId, noticeSchedule
                )) {
                    return skipped();
                }

                throw new IllegalStateException(
                        "Newer schedule notice not available yet"
                );
            }
        }

        var recipientResult =
                customers.findRecipient(customerId);

        if (recipientResult.isEmpty()) {
            return skipped();
        }

        var recipient = recipientResult.orElseThrow();

        NotificationChannel channel =
                NotificationChannel.fromContract(
                        recipient.notificationChannel()
                );

        if (channel != NotificationChannel.EMAIL) {
            return skipped();
        }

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

    // -------------------------------------------------------------------------
    // CANCELLED path — booking may already be CANCELLED, event must be CANCELLED
    // -------------------------------------------------------------------------

    /**
     * Resolves the delivery context for a cancellation notice.
     *
     * <p>Key differences from the UPDATED path:</p>
     * <ul>
     *   <li>The booking status is <em>not</em> required to be CONFIRMED. The durable
     *       Booking recipients list was built before compensation, so the booking may
     *       already be CANCELLED by the time we deliver.</li>
     *   <li>The event snapshot must have status {@code CANCELLED}. Any other status
     *       (PUBLISHED, CLOSED, CANCELLATION_PENDING) makes the notice inapplicable.</li>
     *   <li>No {@code eventVersion} check is performed: cancellation notices carry no
     *       version ({@code event_version IS NULL} as enforced by V9 migration).</li>
     *   <li>The customer's {@code eventChangesEnabled} preference is respected: if disabled,
     *       the notice is SKIPPED. No default is assumed.</li>
     * </ul>
     */
    private EventChangeNoticeWorker.Recipient resolveCancelled(
            UUID bookingId, UUID customerId, UUID eventId
    ) {
        // Verify the event is definitively cancelled.
        var event = events.findSnapshot(eventId)
                .orElseThrow(() -> new IllegalStateException(
                        "Event snapshot unavailable for cancellation notice"
                ));

        if (!"CANCELLED".equals(event.status())) {
            // Event is not yet CANCELLED (may be CANCELLATION_PENDING) — retryable.
            return skipped();
        }

        // Retrieve the customer's email and preferences.
        var recipientResult = customers.findRecipient(customerId);

        if (recipientResult.isEmpty()) {
            return skipped();
        }

        var recipient = recipientResult.orElseThrow();

        NotificationChannel channel =
                NotificationChannel.fromContract(
                        recipient.notificationChannel()
                );

        if (channel != NotificationChannel.EMAIL) {
            return skipped();
        }

        if (!Boolean.TRUE.equals(recipient.eventChangesEnabled())) {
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