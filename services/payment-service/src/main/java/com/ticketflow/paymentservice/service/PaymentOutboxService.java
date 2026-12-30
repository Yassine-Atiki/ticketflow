package com.ticketflow.paymentservice.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentOutbox;
import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaymentOutboxService {

    private final PaymentOutboxRepo outbox;
    private final ObjectMapper mapper;

    public PaymentOutboxService(PaymentOutboxRepo outbox, ObjectMapper mapper) {
        this.outbox = outbox;
        this.mapper = mapper;
    }

    public void enqueue(Payment payment, String eventType) {
        UUID eventId = UUID.randomUUID();
        var payload = new PaymentEvent(
                eventId,
                eventType,
                1,
                Instant.now(),
                payment.getId(),
                payment.getBookingId(),
                payment.getCorrelationId());
        outbox.save(new PaymentOutbox(
                eventId,
                payment.getId(),
                payment.getBookingId(),
                eventType,
                mapper.writeValueAsString(payload)));
    }

    public UUID enqueueRefundResult(PaymentRefundRequest request, String eventType, String failureCode) {
        UUID eventId = request.getResultEventId() == null ? UUID.randomUUID() : request.getResultEventId();
        if (outbox.existsById(eventId)) {
            return eventId;
        }
        return saveRefundResult(request, eventType, failureCode, eventId);
    }

    public UUID requeueRefundResult(PaymentRefundRequest request, String eventType, String failureCode) {
        UUID eventId = request.getResultEventId();
        if (eventId != null) {
            var existing = outbox.findById(eventId);
            if (existing.isPresent()) {
                existing.get().markUnpublished();
                return eventId;
            }
        }
        return enqueueRefundResult(request, eventType, failureCode);
    }

    private UUID saveRefundResult(
            PaymentRefundRequest request, String eventType, String failureCode, UUID eventId) {
        var payload = new RefundResultEvent(
                eventId,
                eventType,
                1,
                Instant.now(),
                request.getBookingId(),
                request.getCorrelationId(),
                new RefundResultPayload(
                        request.getRequestId(),
                        request.getBookingId(),
                        request.getPaymentId(),
                        request.getCancellationId(),
                        failureCode));
        outbox.save(new PaymentOutbox(
                eventId,
                request.getPaymentId(),
                request.getBookingId(),
                eventType,
                mapper.writeValueAsString(payload)));
        return eventId;
    }

    public void enqueueCustomerRefund(Payment payment, BigDecimal refundAmount) {
        UUID eventId = UUID.randomUUID();
        var payload = new CustomerRefundEvent(
                eventId,
                "PaymentRefunded",
                1,
                Instant.now(),
                payment.getBookingId(),
                payment.getCorrelationId(),
                new CustomerRefundPayload(
                        payment.getId(),
                        payment.getBookingId(),
                        refundAmount,
                        payment.getRefundedAmount(),
                        payment.getStatus().name()));
        outbox.save(new PaymentOutbox(
                eventId,
                payment.getId(),
                payment.getBookingId(),
                "PaymentRefunded",
                mapper.writeValueAsString(payload)));
    }

    public record PaymentEvent(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID paymentId,
            UUID bookingId,
            String correlationId) {
    }

    public record RefundResultEvent(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID aggregateId,
            String correlationId,
            RefundResultPayload payload) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RefundResultPayload(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String failureCode) {
    }

    public record CustomerRefundEvent(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID aggregateId,
            String correlationId,
            CustomerRefundPayload payload) {
    }

    public record CustomerRefundPayload(
            UUID paymentId,
            UUID bookingId,
            BigDecimal refundAmount,
            BigDecimal refundedAmount,
            String status) {
    }
}
