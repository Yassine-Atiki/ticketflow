package com.ticketflow.bookingservice.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.event-cancellation.enabled",
        havingValue = "true"
)
public class EventCancellationRequestedListener {

    private final ObjectMapper objectMapper;
    private final EventCancellationService cancellationService;

    public EventCancellationRequestedListener(
            ObjectMapper objectMapper,
            EventCancellationService cancellationService
    ) {
        this.objectMapper = objectMapper;
        this.cancellationService = cancellationService;
    }

    @KafkaListener(
        topics = "${booking.event-cancellation.requested-topic:event.cancellation.requested}",
        groupId = "${booking.event-cancellation.group-id:booking-service}"
    )
    public void onCancellationRequested(
            String message,
            @Header(
                name = KafkaHeaders.RECEIVED_KEY,
                required = false
            ) String key
    ) {

        CancellationRequested event;

        try {
            event = objectMapper.readValue(
                    message,
                    CancellationRequested.class
            );
        } catch (JacksonException error) {
            throw new IllegalArgumentException(
                    "Unreadable EventCancellationRequested message"
            );
        }

        if (event == null
                || event.eventId() == null
                || !"EventCancellationRequested".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.occurredAt() == null
                || event.aggregateId() == null
                || event.correlationId() == null
                || event.correlationId().isBlank()
                || event.correlationId().length() > 100
                || event.payload() == null
                || event.payload().cancellationId() == null
                || event.payload().eventId() == null
                || !event.aggregateId().equals(
                        event.payload().eventId()
                )) {

            throw new IllegalArgumentException(
                    "Invalid EventCancellationRequested message"
            );
        }

        if (key == null
                || !event.aggregateId().toString().equals(key)) {

            throw new IllegalArgumentException(
                    "Invalid EventCancellationRequested Kafka key"
            );
        }

        cancellationService.register(
                event.payload().cancellationId(),
                event.payload().eventId(),
                event.correlationId(),
                event.occurredAt()
        );
    }

    public record CancellationRequested(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID aggregateId,
            String correlationId,
            Payload payload
    ) {}

    public record Payload(
            UUID cancellationId,
            UUID eventId
    ) {}
}