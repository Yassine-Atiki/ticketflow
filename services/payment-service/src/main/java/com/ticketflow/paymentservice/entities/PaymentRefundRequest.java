package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_refund_requests")
public class PaymentRefundRequest {

    @Id
    private UUID requestId;

    @Column(nullable = false)
    private UUID bookingId;

    private UUID paymentId;

    private UUID requestedPaymentId;

    @Column(nullable = false)
    private boolean requestedPaymentRecorded = true;

    private UUID cancellationId;

    @Column(nullable = false, length = 100)
    private String correlationId;

    @Column(length = 40)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RefundRequestStatus status;

    @Column(length = 100)
    private String failureCode;

    private UUID resultEventId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant completedAt;

    protected PaymentRefundRequest() {
    }

    public PaymentRefundRequest(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String correlationId,
            String reason) {
        this.requestId = requestId;
        this.bookingId = bookingId;
        this.paymentId = paymentId;
        this.requestedPaymentId = paymentId;
        this.requestedPaymentRecorded = true;
        this.cancellationId = cancellationId;
        this.correlationId = correlationId;
        this.reason = reason;
        this.status = RefundRequestStatus.WAITING;
        this.createdAt = Instant.now();
    }

    public void attachPayment(UUID resolvedPaymentId) {
        this.paymentId = resolvedPaymentId;
    }

    public void complete(UUID eventId) {
        this.status = RefundRequestStatus.COMPLETED;
        this.failureCode = null;
        this.resultEventId = eventId;
        this.completedAt = Instant.now();
    }

    public void fail(UUID eventId, String code) {
        this.status = RefundRequestStatus.FAILED;
        this.failureCode = code;
        this.resultEventId = eventId;
        this.completedAt = Instant.now();
    }

    public UUID getRequestId() { return requestId; }
    public UUID getBookingId() { return bookingId; }
    public UUID getPaymentId() { return paymentId; }
    public UUID getRequestedPaymentId() { return requestedPaymentId; }
    public boolean isRequestedPaymentRecorded() { return requestedPaymentRecorded; }
    public UUID getCancellationId() { return cancellationId; }
    public String getCorrelationId() { return correlationId; }
    public String getReason() { return reason; }
    public RefundRequestStatus getStatus() { return status; }
    public String getFailureCode() { return failureCode; }
    public UUID getResultEventId() { return resultEventId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
}
