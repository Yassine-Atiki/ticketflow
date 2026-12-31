package com.ticketflow.eventservice.messaging;

import com.ticketflow.eventservice.service.EventService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
@ConditionalOnProperty(name = "event.cancellation.enabled", havingValue = "true")
public class BookingEventCancellationCompletedListener {

    private final ObjectMapper mapper;
    private final EventService eventService;

    public BookingEventCancellationCompletedListener(
            ObjectMapper mapper, EventService eventService
    ) {
        this.mapper = mapper;
        this.eventService = eventService;
    }

    @KafkaListener(
            topics = "${event.kafka.topics.booking-cancellation-completed:booking.event-cancellation.completed}",
            groupId = "${event.kafka.cancellation-group-id:event-service-cancellation}",
            containerFactory = "bookingCancellationListenerFactory",
            properties = {
                    "enable.auto.commit=false",
                    "key.deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                    "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer"
            }
    )
    public void onCompleted(ConsumerRecord<String, String> record) {
        var message = mapper.readTree(record.value());
        if (message == null || !message.isObject()) {
            throw new IllegalArgumentException("Message Booking invalide.");
        }

        var schemaVersion = message.path("schemaVersion");
        if (!"BookingEventCancellationCompleted".equals(message.path("eventType").asText())
                || !schemaVersion.isIntegralNumber()
                || !schemaVersion.asText().equals("1")) {
            throw new IllegalArgumentException("Type ou version du message Booking invalide.");
        }

        UUID.fromString(message.path("eventId").asText());
        UUID eventId = UUID.fromString(message.path("aggregateId").asText());
        var payload = message.path("payload");

        UUID payloadEventId = UUID.fromString(payload.path("eventId").asText());
        UUID cancellationId = UUID.fromString(payload.path("cancellationId").asText());
        String correlationId = message.path("correlationId").asText();

        if (!eventId.equals(payloadEventId)
                || !eventId.toString().equals(record.key())
                || correlationId.isBlank()) {
            throw new IllegalArgumentException("Identifiants du retour Booking incohérents.");
        }

        eventService.completeCancellation(eventId, cancellationId, correlationId);
    }
}