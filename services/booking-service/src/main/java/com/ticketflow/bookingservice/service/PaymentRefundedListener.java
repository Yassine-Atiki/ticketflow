package com.ticketflow.bookingservice.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.payment-listener.enabled",
        havingValue = "true"
)
public class PaymentRefundedListener {

    private final ObjectMapper objectMapper;
    private final BookingProcessedEvents processedEvents;
    private final BookingCancellationService cancellation;

    public PaymentRefundedListener(
            ObjectMapper objectMapper,
            BookingProcessedEvents processedEvents,
            BookingCancellationService cancellation
    ) {
        this.objectMapper = objectMapper;
        this.processedEvents = processedEvents;
        this.cancellation = cancellation;
    }

    @KafkaListener(
            topics = "${booking.kafka.topics.payment-refunded:payment.refunded}",
            groupId = "${booking.kafka.payment-group-id:booking-service}"
    )
    @Transactional
    public void onPaymentRefunded(String json) {
        JsonNode event;
        try {
            event = objectMapper.readTree(json);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Message PaymentRefunded illisible.", exception);
        }
        if (event == null
                || !"PaymentRefunded".equals(text(event, "eventType"))
                || event.path("schemaVersion").asInt() != 1
                || !event.hasNonNull("eventId")
                || !event.hasNonNull("occurredAt")) {
            throw new IllegalArgumentException("Message PaymentRefunded invalide.");
        }
        UUID eventId = UUID.fromString(event.get("eventId").asText());
        if (processedEvents.alreadyProcessed(eventId)) {
            return;
        }
        JsonNode payload = event.path("payload");
        UUID bookingId = uuid(payload, "bookingId");
        if (bookingId == null && event.hasNonNull("aggregateId")) {
            bookingId = UUID.fromString(event.get("aggregateId").asText());
        }
        if (bookingId == null) {
            throw new IllegalArgumentException("Message PaymentRefunded invalide.");
        }
        String status = text(payload, "status");
        boolean fullRefund = status == null || "REFUNDED".equals(status);
        if (fullRefund) {
            cancellation.cancelConfirmedAfterRefund(bookingId, "PAYMENT_REFUNDED", Instant.now());
        }
        processedEvents.markProcessed(eventId, "PaymentRefunded");
    }

    private static String text(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : UUID.fromString(value);
    }
}
