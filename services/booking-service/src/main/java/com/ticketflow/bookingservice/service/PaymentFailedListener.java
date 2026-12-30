package com.ticketflow.bookingservice.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.payment-listener.enabled",
        havingValue = "true"
)
public class PaymentFailedListener {

    private final ObjectMapper objectMapper;
    private final BookingProcessedEvents processedEvents;

    public PaymentFailedListener(ObjectMapper objectMapper, BookingProcessedEvents processedEvents) {
        this.objectMapper = objectMapper;
        this.processedEvents = processedEvents;
    }

    @KafkaListener(
            topics = "${booking.kafka.topics.payment-failed:payment.failed}",
            groupId = "${booking.kafka.payment-group-id:booking-service}"
    )
    @Transactional
    public void onPaymentFailed(String json) {
        PaymentFailed event;
        try {
            event = objectMapper.readValue(json, PaymentFailed.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Message PaymentFailed illisible.", exception);
        }
        if (event == null
                || !"PaymentFailed".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.eventId() == null
                || event.paymentId() == null
                || event.bookingId() == null
                || event.occurredAt() == null
                || event.correlationId() == null
                || event.correlationId().isBlank()) {
            throw new IllegalArgumentException("Message PaymentFailed invalide.");
        }
        if (processedEvents.alreadyProcessed(event.eventId())) {
            return;
        }
        processedEvents.markProcessed(event.eventId(), "PaymentFailed");
    }

    private record PaymentFailed(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID paymentId,
            UUID bookingId,
            String correlationId
    ) {}
}
