package com.ticketflow.bookingservice.persistence;

import com.ticketflow.bookingservice.service.BookingPricing;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "booking")
@Getter
public class Booking {

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(nullable = false)
    private String status;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "booking", cascade = CascadeType.PERSIST)
    private List<BookingLine> lines = new ArrayList<>();

    protected Booking() {
        // Utilisé par JPA pour relire une réservation.
    }

    public Booking(
            UUID bookingId,
            UUID customerId,
            UUID eventId,
            String idempotencyKey,
            BookingPricing.Quote quote,
            Instant createdAt,
            Instant expiresAt
    ) {
        this.id = bookingId;
        this.customerId = customerId;
        this.eventId = eventId;
        this.idempotencyKey = idempotencyKey;
        this.status = "PENDING_PAYMENT";
        this.totalAmount = quote.totalAmount();
        this.currency = quote.currency();
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.expiresAt = expiresAt;

        for (var line : quote.lines()) {
            lines.add(new BookingLine(this, line));
        }
    }

    public List<BookingLine> getLines() {
        return List.copyOf(lines);
    }
}