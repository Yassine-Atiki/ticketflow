package com.ticketflow.paymentservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_outbox")
public class PaymentOutbox {

    @Id
    private UUID eventId;

    private UUID paymentId;

    @Column(nullable = false)
    private UUID bookingId;

    @Column(nullable = false, length = 40)
    private String eventType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant publishedAt;

    protected PaymentOutbox() {
    }

    public PaymentOutbox(UUID eventId, UUID paymentId, UUID bookingId, String eventType, String payload) {
        this.eventId = eventId;
        this.paymentId = paymentId;
        this.bookingId = bookingId;
        this.eventType = eventType;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public void markPublished() {
        this.publishedAt = Instant.now();
    }

    public void markUnpublished() {
        this.publishedAt = null;
    }

    public UUID getEventId() { return eventId; }
    public UUID getPaymentId() { return paymentId; }
    public UUID getBookingId() { return bookingId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
}
