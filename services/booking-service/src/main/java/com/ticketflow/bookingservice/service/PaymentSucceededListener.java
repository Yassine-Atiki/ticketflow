package com.ticketflow.bookingservice.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.payment-listener.enabled",
        havingValue = "true"
)
public class PaymentSucceededListener {

    private final ObjectMapper objectMapper;
    private final BookingConfirmationService confirmation;
    private final BookingProcessedEvents processedEvents;

    public PaymentSucceededListener(
            ObjectMapper objectMapper,
            BookingConfirmationService confirmation,
            BookingProcessedEvents processedEvents
    ) {
        this.objectMapper = objectMapper;
        this.confirmation = confirmation;
        this.processedEvents = processedEvents;
    }

    @KafkaListener(
            topics = "${booking.kafka.topics.payment-succeeded:payment.succeeded}",
            groupId = "${booking.kafka.payment-group-id:booking-service}"
    )
    @org.springframework.transaction.annotation.Transactional
    public void onPaymentSucceeded(String json) {
        PaymentSucceeded event;

        try {
            event = objectMapper.readValue(json, PaymentSucceeded.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Message PaymentSucceeded illisible.", exception);
        }

        if (event == null
                || !"PaymentSucceeded".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.eventId() == null
                || event.paymentId() == null
                || event.bookingId() == null
                || event.occurredAt() == null
                || event.correlationId() == null
                || event.correlationId().isBlank()) {
            throw new IllegalArgumentException("Message PaymentSucceeded invalide.");
        }

        if (processedEvents.alreadyProcessed(event.eventId())) {
            return;
        }

        var result = confirmation.processPayment(event.bookingId(), event.paymentId().toString(), Instant.now());
        processedEvents.markProcessed(event.eventId(), "PaymentSucceeded");
        if (result == BookingConfirmationService.PaymentResult.REVIEW_REQUIRED) {
            org.slf4j.LoggerFactory.getLogger(PaymentSucceededListener.class)
                    .warn("Payment {} requires review for booking {}.", event.paymentId(), event.bookingId());
        }
    }

    private record PaymentSucceeded(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID paymentId,
            UUID bookingId,
            String correlationId
    ) {}
}