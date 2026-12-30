package com.ticketflow.paymentservice.service;

import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "payment.refund-listener.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentRefundRequestedListener {

    private final ObjectMapper objectMapper;
    private final PaymentRefundCompensationService compensation;

    public PaymentRefundRequestedListener(
            ObjectMapper objectMapper, PaymentRefundCompensationService compensation) {
        this.objectMapper = objectMapper;
        this.compensation = compensation;
    }

    @KafkaListener(
            topics = "${payment.kafka.topics.payment-refund-requested:payment.refund.requested}",
            groupId = "${payment.kafka.refund-group-id:payment-service-refunds}")
    public void onRefundRequested(
            String json,
            @Header(name = KafkaHeaders.RECEIVED_KEY, required = false) String key) {
        RefundRequested event;
        try {
            event = objectMapper.readValue(json, RefundRequested.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Unreadable PaymentRefundRequested message.", exception);
        }

        if (event == null
                || !"PaymentRefundRequested".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.eventId() == null
                || event.occurredAt() == null
                || event.aggregateId() == null
                || event.correlationId() == null
                || event.correlationId().isBlank()
                || event.correlationId().length() > 100
                || event.payload() == null
                || event.payload().requestId() == null
                || event.payload().bookingId() == null
                || !event.eventId().equals(event.payload().requestId())
                || !event.aggregateId().equals(event.payload().bookingId())
                || key == null
                || !event.aggregateId().toString().equals(key)) {
            throw new IllegalArgumentException("Invalid PaymentRefundRequested message.");
        }

        if ("LATE_PAYMENT".equals(event.payload().reason()) && event.payload().paymentId() == null) {
            throw new IllegalArgumentException("Late payment refund requires paymentId.");
        }

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                event.payload().requestId(),
                event.payload().bookingId(),
                event.payload().paymentId(),
                event.payload().cancellationId(),
                event.correlationId(),
                event.payload().reason()));
    }

    record RefundRequested(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID aggregateId,
            String correlationId,
            Payload payload) {
    }

    record Payload(
            UUID requestId,
            UUID cancellationId,
            UUID bookingId,
            UUID paymentId,
            String reason) {
    }
}
