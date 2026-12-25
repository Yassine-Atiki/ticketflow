package com.ticketflow.notificationservice;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

/**
 * Kafka listener for the {@code event.cancelled} topic.
 *
 * <p>Activated only when {@code notification.event-cancelled.enabled=true}.
 * Requires both the Booking integration ({@code notification.booking.enabled=true})
 * and the Booking client credentials to be configured, because
 * {@link EventCancelledProcessor} calls {@link CancellationRecipientLookup}.</p>
 *
 * <p>The listener is intentionally thin: it deserialises, delegates to
 * {@link EventCancelledProcessor#process} and lets the Kafka error handler
 * manage retries and DLT forwarding. It does NOT catch or suppress exceptions.</p>
 *
 * <h3>Message key</h3>
 * <p>Expected Kafka key: {@code aggregateId.toString()} (the cancelled event id).
 * Key coherence is validated in this listener by comparing
 * the Kafka key with {@code message.aggregateId()}.</p>
 *
 * <h3>Contract assumption</h3>
 * <p>See {@link EventCancelledEvent} for the assumed schema extension
 * ({@code payload.cancellationId}). This feature must be validated with Oumaima
 * before the property is set to {@code true} in production.</p>
 */
@Component
@ConditionalOnProperty(
        name = "notification.event-cancelled.enabled",
        havingValue = "true"
)
public class EventCancelledListener {

    private final ObjectMapper objectMapper;
    private final EventCancelledProcessor processor;

    public EventCancelledListener(
            ObjectMapper objectMapper,
            EventCancelledProcessor processor
    ) {
        this.objectMapper = objectMapper;
        this.processor = processor;
    }

    @KafkaListener(
            topics = "${notification.kafka.topics.event-cancelled:event.cancelled}",
            groupId = "${notification.kafka.event-cancelled-group-id:notification-service-event-cancelled}",
            containerFactory = "eventCancelledKafkaListenerContainerFactory",
            properties = {
                    "enable.auto.commit=false",
                    "auto.offset.reset=earliest",
                    "key.deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                    "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer"
            }
    )
    public void onEventCancelled(
            @Header(name = KafkaHeaders.RECEIVED_KEY, required = false)
            String key,
            String message
    ) {

        EventCancelledEvent event;

        try {
            event = objectMapper.readValue(
                    message,
                    EventCancelledEvent.class
            );
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "Invalid EventCancelled JSON message"
            );
        }

        if (event == null) {
            throw new IllegalArgumentException(
                    "Missing EventCancelled message");
        }

        event.validate();

        if (!event.aggregateId().toString().equals(key)) {
            throw new IllegalArgumentException(
                    "Kafka key does not match aggregateId"
            );
        }

        processor.process(event);
    }
}
