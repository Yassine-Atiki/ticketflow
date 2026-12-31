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
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(
        name = "booking.event-cancellation.enabled",
        havingValue = "true"
)
public class PaymentCompensationPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final String topic;

    public PaymentCompensationPublisher(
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
        fixedDelayString = "${booking.event-cancellation.publisher-delay:PT5S}"
    )
    @Transactional
    public void publishRefund() {
        publishNext(true);
    }

    @Scheduled(
        fixedDelayString = "${booking.event-cancellation.publisher-delay:PT5S}"
    )
    @Transactional
    public void publishPendingPayment() {
        publishNext(false);
    }

    private void publishNext(boolean refund) {

        String table = refund
                ? "booking_event_cancellation_refund"
                : "booking_event_cancellation_pending_payment";

        String referenceColumn = refund
                ? "r.payment_reference"
                : "CAST(NULL AS VARCHAR)";

        String sql = """
                SELECT r.request_id,
                       r.cancellation_id,
                       r.booking_id,
                       r.created_at,
                       c.correlation_id,
                       %s AS payment_reference
                FROM %s r
                JOIN booking_event_cancellation c
                  ON c.cancellation_id = r.cancellation_id
                WHERE r.published_at IS NULL
                ORDER BY r.created_at, r.request_id
                LIMIT 1
                FOR UPDATE OF r SKIP LOCKED
                """.formatted(referenceColumn, table);

        var pending = jdbc.query(sql, (row, index) ->
                new Compensation(
                        row.getObject("request_id", UUID.class),
                        row.getObject("cancellation_id", UUID.class),
                        row.getObject("booking_id", UUID.class),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getString("correlation_id"),
                        row.getString("payment_reference")
                )
        );

        if (pending.isEmpty()) {
            return;
        }

        var request = pending.getFirst();

        var payload = new HashMap<String, Object>();

        payload.put("requestId", request.requestId());
        payload.put("cancellationId", request.cancellationId());
        payload.put("bookingId", request.bookingId());

        if (request.paymentReference() != null) {
            try {
                payload.put(
                        "paymentId",
                        UUID.fromString(request.paymentReference())
                );
            } catch (IllegalArgumentException error) {
                throw new IllegalStateException(
                        "Payment reference is not a valid payment UUID",
                        error
                );
            }
        }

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

        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Payment compensation publication interrupted",
                    error
            );

        } catch (Exception error) {
            throw new IllegalStateException(
                    "Payment compensation publication failed",
                    error
            );
        }

        jdbc.update(
                "UPDATE " + table
                + " SET published_at = CURRENT_TIMESTAMP"
                + " WHERE request_id = ?"
                + " AND published_at IS NULL",
                request.requestId()
        );
    }

    private record Compensation(
            UUID requestId,
            UUID cancellationId,
            UUID bookingId,
            OffsetDateTime createdAt,
            String correlationId,
            String paymentReference
    ) {}
}