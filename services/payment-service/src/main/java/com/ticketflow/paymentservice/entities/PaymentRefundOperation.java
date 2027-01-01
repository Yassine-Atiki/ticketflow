package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_refund_operations")
public class PaymentRefundOperation {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID paymentId;

    @Column(nullable = false, unique = true, length = 255)
    private String idempotencyKey;

    @Column(precision = 12, scale = 2)
    private BigDecimal requestedAmount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal appliedAmount;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentRefundOperation() {
    }

    public PaymentRefundOperation(
            UUID paymentId, String idempotencyKey, BigDecimal requestedAmount, BigDecimal appliedAmount) {
        this.id = UUID.randomUUID();
        this.paymentId = paymentId;
        this.idempotencyKey = idempotencyKey;
        this.requestedAmount = requestedAmount;
        this.appliedAmount = appliedAmount;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public BigDecimal getRequestedAmount() { return requestedAmount; }
    public BigDecimal getAppliedAmount() { return appliedAmount; }
    public Instant getCreatedAt() { return createdAt; }
}
