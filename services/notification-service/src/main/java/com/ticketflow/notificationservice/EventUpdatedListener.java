package com.ticketflow.notificationservice;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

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
    public void onEventUpdated(String message) {

        var event = objectMapper.readValue(
                message,
                EventUpdatedEvent.class
        );

        if (event == null) {
            throw new IllegalArgumentException(
                    "Missing EventUpdated message"
            );
        }

        event.validate();

        processor.process(event);
    }
}