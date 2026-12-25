package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processes a validated {@link EventCancelledEvent} in a single transaction.
 *
 * <h3>Responsibilities</h3>
 * <ol>
 *   <li>Guard against replay: an event can be cancelled only once; a repeated message with
 *       the same {@code cancellationId} is silently ignored (all inserts use ON CONFLICT DO
 *       NOTHING).</li>
 *   <li>Neutralise pending reminders for the event so the reminder worker never sends a
 *       reminder after cancellation.</li>
 *   <li>Retrieve the durable, pre-compensation recipients list from Booking Service.</li>
 *   <li>Enqueue one cancellation notice per recipient in {@code event_change_notice}.</li>
 * </ol>
 *
 * <h3>What this processor deliberately does NOT do</h3>
 * <ul>
 *   <li>It does NOT query the current list of CONFIRMED bookings. Those may already be
 *       CANCELLED by the time Notification acts on this event.</li>
 *   <li>It does NOT trigger refunds or interact with Payment or Ticket services.</li>
 *   <li>It does NOT verify the Event Service snapshot — the message itself carries the
 *       definitive status ("CANCELLED") and the cancellationId. Fetching the snapshot
 *       would add latency and a network dependency without adding safety.</li>
 * </ul>
 *
 * <h3>Error handling</h3>
 * <ul>
 *   <li>Booking 404 (cancellation not found) → {@link IllegalStateException} (retryable).</li>
 *   <li>Booking 409 (cancellation still PENDING) → {@link CancellationStillPendingException}
 *       (retryable, the saga is not yet complete).</li>
 *   <li>Booking transient failure (5xx, timeout) → {@link IllegalStateException}
 *       (retryable).</li>
 *   <li>Validation errors → {@link IllegalArgumentException} (non-retryable → DLT).</li>
 * </ul>
 */
@Service
@ConditionalOnProperty(
        name = "notification.event-cancelled.enabled",
        havingValue = "true"
)
public class EventCancelledProcessor {

    private final EventReminderRepository reminders;
    private final CancellationRecipientLookup cancellationLookup;
    private final EventChangeNoticeRepository notices;

    public EventCancelledProcessor(
            EventReminderRepository reminders,
            CancellationRecipientLookup cancellationLookup,
            EventChangeNoticeRepository notices
    ) {
        this.reminders = reminders;
        this.cancellationLookup = cancellationLookup;
        this.notices = notices;
    }

    /**
     * Processes the event in a single transaction.
     *
     * <p>Transaction boundary: all reminder neutralisations and notice enqueue calls
     * commit together, or none do. If Booking is unavailable, the transaction rolls back
     * and the message is retried by the Kafka error handler.</p>
     */
    @Transactional
    public void process(EventCancelledEvent message) {

        message.validate();

        UUID eventId = message.aggregateId();
        UUID cancellationId = message.payload().cancellationId();
        Instant now = Instant.now();

        // 1. Neutralise pending reminders before fetching recipients, so the reminder worker
        //    can never fire after we commit — even if it reads between our two operations.
        reminders.cancelPendingForEvent(eventId, now);

        // 2. Retrieve the durable recipients list from Booking Service.
        //    The list was built atomically before any booking was compensated and is
        //    immutable once the cancellation is COMPLETED.
        var result = cancellationLookup.findAll(eventId, cancellationId);

        switch (result) {
            case CancellationRecipientLookup.Result.NotFound notFound -> throw new IllegalStateException(
                    "Cancellation recipients not found in Booking Service for cancellationId=" + cancellationId);

            case CancellationRecipientLookup.Result.Pending pending -> throw new CancellationStillPendingException(
                    "Booking saga not yet COMPLETED for cancellationId=" + cancellationId);

            case CancellationRecipientLookup.Result.Found found -> {
                // 3. Enqueue one cancellation notice per recipient.
                //    enqueueCancellation uses (cancellationId, bookingId) as PK — idempotent.
                for (var entry : found.recipients()) {
                    notices.enqueueCancellation(
                            cancellationId,
                            entry.bookingId(),
                            entry.customerId(),
                            eventId
                    );
                }
            }
        }
    }

    /**
     * Thrown when the Booking cancellation saga is not yet COMPLETED (HTTP 409).
     * The Kafka error handler will retry the message after the configured back-off.
     */
    static final class CancellationStillPendingException extends RuntimeException {
        CancellationStillPendingException(String message) {
            super(message);
        }
    }
}
