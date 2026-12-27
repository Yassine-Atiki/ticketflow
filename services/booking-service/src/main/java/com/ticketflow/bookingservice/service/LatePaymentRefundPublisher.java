package com.ticketflow.bookingservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(
        name = "booking.late-payment-refund.enabled",
        havingValue = "true"
)
public class LatePaymentRefundPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final String topic;

    public LatePaymentRefundPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            ObjectMapper objectMapper,
            @Value("${booking.kafka.topics.payment-refund-requested:payment.refund.requested}")
            String topic
    ) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    @Scheduled(
            fixedDelayString = "${booking.late-payment-refund.publisher-delay:PT5S}"
    )
    @Transactional
    public void publishNext() {

        var pending = jdbc.query("""
                SELECT request_id,
                       booking_id,
                       payment_id,
                       correlation_id,
                       created_at
                FROM booking_late_payment_refund
                WHERE published_at IS NULL
                ORDER BY created_at, request_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """, (row, index) -> new RefundRequest(
                row.getObject("request_id", UUID.class),
                row.getObject("booking_id", UUID.class),
                row.getObject("payment_id", UUID.class),
                row.getString("correlation_id"),
                row.getObject("created_at", OffsetDateTime.class)
        ));

        if (pending.isEmpty()) {
            return;
        }

        var request = pending.getFirst();

        var payload = Map.of(
                "requestId", request.requestId(),
                "bookingId", request.bookingId(),
                "paymentId", request.paymentId(),
                "reason", "LATE_PAYMENT"
        );

        var message = Map.of(
                "eventId", request.requestId(),
                "eventType", "PaymentRefundRequested",
                "schemaVersion", 1,
                "occurredAt", request.createdAt().toInstant().toString(),
                "aggregateId", request.bookingId(),
                "correlationId", request.correlationId(),
                "payload", payload
        );

        try {
            kafka.send(
                    topic,
                    request.bookingId().toString(),
                    objectMapper.writeValueAsString(message)
            ).get(5, TimeUnit.SECONDS);

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Late payment refund publication interrupted",
                    exception
            );

        } catch (ExecutionException | TimeoutException exception) {
            throw new IllegalStateException(
                    "Late payment refund publication failed",
                    exception
            );
        }

        jdbc.update("""
                UPDATE booking_late_payment_refund
                SET published_at = CURRENT_TIMESTAMP
                WHERE request_id = ?
                  AND published_at IS NULL
                """, request.requestId());
    }

    private record RefundRequest(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            String correlationId,
            OffsetDateTime createdAt
    ) {}
}
