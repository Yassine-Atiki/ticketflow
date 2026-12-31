package com.ticketflow.bookingservice.service;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.refund-result.enabled",
        havingValue = "true"
)
public class PaymentRefundResultListener {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentRefundResultListener.class);

    private final ObjectMapper objectMapper;
    private final PaymentRefundResultService service;
    private final String refundedTopic;
    private final String failedTopic;

    public PaymentRefundResultListener(
            ObjectMapper objectMapper,
            PaymentRefundResultService service,
            @Value("${booking.kafka.topics.payment-refunded:payment.refunded}")
            String refundedTopic,
            @Value("${booking.kafka.topics.payment-refund-failed:payment.refund.failed}")
            String failedTopic
    ) {
        this.objectMapper = objectMapper;
        this.service = service;
        this.refundedTopic = refundedTopic;
        this.failedTopic = failedTopic;
    }

    @KafkaListener(
            topics = {
                    "${booking.kafka.topics.payment-refunded:payment.refunded}",
                    "${booking.kafka.topics.payment-refund-failed:payment.refund.failed}"
            },
            groupId = "${booking.kafka.refund-result-group-id:booking-service-refund-results}"
    )
    public void onRefundResult(
            ConsumerRecord<String, String> record
    ) {
        RefundEvent event;

        try {
            event = objectMapper.readValue(
                    record.value(),
                    RefundEvent.class
            );
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "Unreadable payment refund result.",
                    exception
            );
        }

        PaymentRefundResultService.Status status;
        String expectedType;

        if (refundedTopic.equals(record.topic())) {
            status = PaymentRefundResultService.Status.REFUNDED;
            expectedType = "PaymentRefunded";

        } else if (failedTopic.equals(record.topic())) {
            status = PaymentRefundResultService.Status.FAILED;
            expectedType = "PaymentRefundFailed";

        } else {
            throw new IllegalArgumentException(
                    "Unexpected refund result topic."
            );
        }

        if (event == null
                || !expectedType.equals(event.eventType())
                || event.schemaVersion() != 1
                || event.eventId() == null
                || event.occurredAt() == null
                || event.aggregateId() == null
                || event.payload() == null
                || !event.aggregateId().equals(
                        event.payload().bookingId()
                )
                || !event.aggregateId().toString().equals(
                        record.key()
                )) {
            throw new IllegalArgumentException(
                    "Invalid refund result envelope."
            );
        }

        var payload = event.payload();

        boolean inserted = service.recordResult(
                new PaymentRefundResultService.RefundResult(
                        event.eventId(),
                        event.occurredAt(),
                        payload.requestId(),
                        payload.bookingId(),
                        payload.paymentId(),
                        payload.cancellationId(),
                        event.correlationId(),
                        status,
                        payload.failureCode()
                )
        );

        if (inserted) {
            log.info(
                    "Refund result recorded: requestId={}, paymentId={}, status={}",
                    payload.requestId(),
                    payload.paymentId(),
                    status
            );
        }
    }

    record RefundEvent(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID aggregateId,
            String correlationId,
            Payload payload
    ) {}

    record Payload(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String failureCode
    ) {}
}
