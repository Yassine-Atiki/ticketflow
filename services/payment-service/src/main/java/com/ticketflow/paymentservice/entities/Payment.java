package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column
    private UUID customerId;

    @Column(nullable = false)
    private UUID bookingId;

    @Column(unique = true)
    private UUID activeBookingId;

    @Column(nullable = false, length = 100)
    private String payerName;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal refundedAmount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentStatus status;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(nullable = false, unique = true, length = 255)
    private String idempotencyKey;

    @Column(nullable = false, length = 255)
    private String correlationId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected Payment() {
        // required by JPA
    }

    public Payment(UUID customerId, UUID bookingId, String payerName, BigDecimal amount, String currency,
                   String provider, String idempotencyKey, String correlationId, PaymentStatus status) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.bookingId = bookingId;
        this.payerName = payerName;
        this.amount = amount;
        this.refundedAmount = BigDecimal.ZERO.setScale(2);
        this.currency = currency;
        this.status = status;
        this.provider = provider;
        this.idempotencyKey = idempotencyKey;
        this.correlationId = correlationId;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
        refreshActiveBooking();
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
        if (refundedAmount == null) {
            refundedAmount = BigDecimal.ZERO.setScale(2);
        }
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        refreshActiveBooking();
    }

    public void markSucceeded() {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.SUCCEEDED;
        refreshActiveBooking();
        touch();
    }

    public void markFailed() {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.FAILED;
        refreshActiveBooking();
        touch();
    }

    public void cancel() {
        requireStatus(PaymentStatus.PENDING);
        this.status = PaymentStatus.CANCELLED;
        refreshActiveBooking();
        touch();
    }

    public void refund(BigDecimal refundAmount) {
        if (status != PaymentStatus.SUCCEEDED && status != PaymentStatus.PARTIALLY_REFUNDED) {
            throw new IllegalStateException("Only a succeeded payment can be refunded");
        }
        BigDecimal next = refundedAmount.add(refundAmount);
        if (next.compareTo(amount) > 0) {
            throw new IllegalStateException("Refund exceeds the remaining amount");
        }
        this.refundedAmount = next;
        this.status = next.compareTo(amount) == 0
                ? PaymentStatus.REFUNDED
                : PaymentStatus.PARTIALLY_REFUNDED;
        refreshActiveBooking();
        touch();
    }

    public void refundRemaining() {
        BigDecimal remaining = remainingRefundable();
        if (remaining.signum() > 0) {
            refund(remaining);
        } else if (status != PaymentStatus.REFUNDED) {
            throw new IllegalStateException("Only a succeeded payment can be refunded");
        }
    }

    public BigDecimal remainingRefundable() {
        return amount.subtract(refundedAmount);
    }

    private void requireStatus(PaymentStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Payment is " + status);
        }
    }

    private void refreshActiveBooking() {
        this.activeBookingId = holdsBooking(status) ? bookingId : null;
    }

    static boolean holdsBooking(PaymentStatus status) {
        return status == PaymentStatus.PENDING
                || status == PaymentStatus.SUCCEEDED
                || status == PaymentStatus.PARTIALLY_REFUNDED;
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public UUID getBookingId() { return bookingId; }
    public UUID getActiveBookingId() { return activeBookingId; }
    public String getPayerName() { return payerName; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getRefundedAmount() { return refundedAmount; }
    public String getCurrency() { return currency; }
    public PaymentStatus getStatus() { return status; }
    public String getProvider() { return provider; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
