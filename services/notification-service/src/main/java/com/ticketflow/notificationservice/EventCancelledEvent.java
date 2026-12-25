package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;

/**
 * Kafka message consumed from the {@code event.cancelled} topic.
 *
 * <p>Structure aligned with {@code EventLifecycleMessage} published by Event Service
 * (schemaVersion=1, eventType="EventCancelled", payload.status="CANCELLED").</p>
 *
 * <h3>Contract assumption</h3>
 * <p>The {@code cancellationId} field is carried in the payload. This is an <em>assumed
 * extension</em> of the current {@code EventLifecycleMessage} schema: Event Service does not
 * yet publish this field. This listener is therefore disabled by default
 * ({@code notification.event-cancelled.enabled=false}) and must be validated with Oumaima
 * before activation.</p>
 *
 * <p>All validation failures throw {@link IllegalArgumentException}, which the Kafka error
 * handler routes directly to the DLT without retry.</p>
 */
public record EventCancelledEvent(
        UUID eventId,          // unique message identifier
        UUID aggregateId,      // event domain identifier (the cancelled event)
        String eventType,      // must be exactly "EventCancelled"
        Instant occurredAt,
        String correlationId,  // non-null, non-blank, UUID of the cancellation saga
        int schemaVersion,     // must be 1
        Payload payload
) {

    public record Payload(
            String status,         // must be "CANCELLED"
            UUID cancellationId    // identifier of the BookingEventCancellation saga
    ) {}

    /**
     * Validates all mandatory fields and semantic constraints.
     * Any violation must be treated as a non-retryable protocol error → DLT.
     */
    public void validate() {
        if (eventId == null
                || aggregateId == null
                || !"EventCancelled".equals(eventType)
                || occurredAt == null
                || correlationId == null
                || correlationId.isBlank()
                || schemaVersion != 1
                || payload == null
                || !"CANCELLED".equals(payload.status())
                || payload.cancellationId() == null) {

            throw new IllegalArgumentException(
                    "Invalid EventCancelled message: missing or unexpected field values");
        }
    }
}
