package com.ticketflow.notificationservice;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

@Component
@ConditionalOnProperty(
        name = "notification.event-updated.enabled",
        havingValue = "true"
)
public class EventUpdatedListener {

    private final ObjectMapper objectMapper;
    private final EventUpdatedProcessor processor;

    public EventUpdatedListener(
            ObjectMapper objectMapper,
            EventUpdatedProcessor processor
    ) {
        this.objectMapper = objectMapper;
        this.processor = processor;
    }

    @KafkaListener(
        topics = "${notification.kafka.topics.event-updated:event.updated}",
        groupId = "${notification.kafka.group-id:notification-service}",
        containerFactory = "eventUpdatedKafkaListenerContainerFactory",
        properties = {
            "enable.auto.commit=false",
            "auto.offset.reset=earliest",
            "key.deserializer=org.apache.kafka.common.serialization.StringDeserializer",
            "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer"
        }
    )
    public void onEventUpdated(
            @Header(name = KafkaHeaders.RECEIVED_KEY, required = false)
            String key,
            String message
    ) {

        EventUpdatedEvent event;

        try {
            event = objectMapper.readValue(
                    message,
                    EventUpdatedEvent.class
            );
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "Invalid EventUpdated JSON message"
            );
        }

        if (event == null) {
            throw new IllegalArgumentException(
                    "Missing EventUpdated message"
            );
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