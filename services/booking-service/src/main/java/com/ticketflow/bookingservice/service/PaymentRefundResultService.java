package com.ticketflow.bookingservice.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

@Service
public class PaymentRefundResultService {

    public enum Status {
        REFUNDED,
        FAILED
    }

    public record RefundResult(
            UUID eventId,
            Instant occurredAt,
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String correlationId,
            Status status,
            String failureCode
    ) {}

    private record Request(
            UUID bookingId,
            UUID cancellationId,
            String paymentReference,
            String correlationId
    ) {}

    private record StoredResult(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String correlationId,
            String status,
            String failureCode
    ) {}

    private final JdbcTemplate jdbc;

    public PaymentRefundResultService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public boolean recordResult(RefundResult result) {

        validate(result);

        var requests = jdbc.query("""
                SELECT booking_id,
                       CAST(NULL AS UUID) AS cancellation_id,
                       CAST(payment_id AS VARCHAR) AS payment_reference,
                       correlation_id
                FROM booking_late_payment_refund
                WHERE request_id = ?

                UNION ALL

                SELECT r.booking_id,
                       r.cancellation_id,
                       r.payment_reference,
                       c.correlation_id
                FROM booking_event_cancellation_refund r
                JOIN booking_event_cancellation c
                  ON c.cancellation_id = r.cancellation_id
                WHERE r.request_id = ?

                UNION ALL

                SELECT r.booking_id,
                       r.cancellation_id,
                       CAST(NULL AS VARCHAR) AS payment_reference,
                       c.correlation_id
                FROM booking_event_cancellation_pending_payment r
                JOIN booking_event_cancellation c
                  ON c.cancellation_id = r.cancellation_id
                WHERE r.request_id = ?
                """, (row, index) -> new Request(
                row.getObject("booking_id", UUID.class),
                row.getObject("cancellation_id", UUID.class),
                row.getString("payment_reference"),
                row.getString("correlation_id")
        ),
                result.requestId(),
                result.requestId(),
                result.requestId()
        );

        if (requests.isEmpty()) {
            throw new IllegalStateException(
                    "Refund request not found."
            );
        }

        if (requests.size() != 1) {
            throw new IllegalArgumentException(
                    "Ambiguous refund request."
            );
        }

        var request = requests.getFirst();

        if (!request.bookingId().equals(result.bookingId())
                || !Objects.equals(
                        request.cancellationId(),
                        result.cancellationId()
                )
                || !request.correlationId().equals(
                        result.correlationId()
                )
                || (request.paymentReference() != null
                    && !request.paymentReference().equalsIgnoreCase(
                            result.paymentId().toString()
                    ))) {
            throw new IllegalArgumentException(
                    "Refund result does not match the original request."
            );
        }

        var owners = jdbc.query("""
                SELECT booking_id
                FROM booking_payment_owner
                WHERE payment_reference = ?
                """, (row, index) ->
                row.getObject("booking_id", UUID.class),
                result.paymentId().toString()
        );

        if (!owners.isEmpty()
                && !owners.getFirst().equals(result.bookingId())) {
            throw new IllegalArgumentException(
                    "Payment belongs to another booking."
            );
        }

        int inserted = jdbc.update("""
                INSERT INTO booking_payment_refund_result (
                    request_id,
                    payment_id,
                    event_id,
                    booking_id,
                    cancellation_id,
                    correlation_id,
                    status,
                    failure_code,
                    occurred_at,
                    received_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                result.requestId(),
                result.paymentId(),
                result.eventId(),
                result.bookingId(),
                result.cancellationId(),
                result.correlationId(),
                result.status().name(),
                result.failureCode(),
                result.occurredAt().atOffset(ZoneOffset.UTC),
                Instant.now().atOffset(ZoneOffset.UTC)
        );

        if (inserted == 1) {
            return true;
        }

        var existing = jdbc.query("""
                SELECT request_id,
                       booking_id,
                       payment_id,
                       cancellation_id,
                       correlation_id,
                       status,
                       failure_code
                FROM booking_payment_refund_result
                WHERE event_id = ?
                   OR (request_id = ? AND payment_id = ?)
                """, (row, index) -> new StoredResult(
                row.getObject("request_id", UUID.class),
                row.getObject("booking_id", UUID.class),
                row.getObject("payment_id", UUID.class),
                row.getObject("cancellation_id", UUID.class),
                row.getString("correlation_id"),
                row.getString("status"),
                row.getString("failure_code")
        ),
                result.eventId(),
                result.requestId(),
                result.paymentId()
        );

        if (existing.size() != 1) {
            throw new IllegalArgumentException(
                    "Conflicting refund results."
            );
        }

        var stored = existing.getFirst();

        if (!stored.requestId().equals(result.requestId())
                || !stored.bookingId().equals(result.bookingId())
                || !stored.paymentId().equals(result.paymentId())
                || !Objects.equals(
                        stored.cancellationId(),
                        result.cancellationId()
                )
                || !stored.correlationId().equals(
                        result.correlationId()
                )
                || !stored.status().equals(result.status().name())
                || !Objects.equals(
                        stored.failureCode(),
                        result.failureCode()
                )) {
            throw new IllegalArgumentException(
                    "Contradictory refund result."
            );
        }

        // Idempotent replay or equivalent result.
        return false;
    }

    private void validate(RefundResult result) {

        if (result == null
                || result.eventId() == null
                || result.occurredAt() == null
                || result.requestId() == null
                || result.bookingId() == null
                || result.paymentId() == null
                || result.status() == null
                || result.correlationId() == null
                || result.correlationId().isBlank()
                || result.correlationId().length() > 100) {
            throw new IllegalArgumentException(
                    "Invalid refund result."
            );
        }

        if (result.status() == Status.REFUNDED
                && result.failureCode() != null) {
            throw new IllegalArgumentException(
                    "Successful refund must not contain a failure code."
            );
        }

        if (result.status() == Status.FAILED
                && (result.failureCode() == null
                    || !result.failureCode().matches(
                            "[A-Z][A-Z0-9_]{0,99}"
                    ))) {
            throw new IllegalArgumentException(
                    "Invalid refund failure code."
            );
        }
    }
}
