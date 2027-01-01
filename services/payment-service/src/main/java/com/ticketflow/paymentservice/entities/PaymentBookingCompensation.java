package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_booking_compensations")
public class PaymentBookingCompensation {

    @Id
    private UUID bookingId;

    private UUID cancellationId;

    @Column(nullable = false, length = 100)
    private String correlationId;

    @Column(length = 40)
    private String reason;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentBookingCompensation() {
    }

    public PaymentBookingCompensation(
            UUID bookingId, UUID cancellationId, String correlationId, String reason) {
        this.bookingId = bookingId;
        this.cancellationId = cancellationId;
        this.correlationId = correlationId;
        this.reason = reason;
        this.createdAt = Instant.now();
    }

    public UUID getBookingId() { return bookingId; }
    public UUID getCancellationId() { return cancellationId; }
    public String getCorrelationId() { return correlationId; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
}
