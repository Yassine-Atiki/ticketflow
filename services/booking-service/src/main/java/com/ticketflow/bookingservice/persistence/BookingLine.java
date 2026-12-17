package com.ticketflow.bookingservice.persistence;

import com.ticketflow.bookingservice.service.BookingPricing;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "booking_line")
@Getter
public class BookingLine {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(name = "ticket_tier_id", nullable = false)
    private UUID ticketTierId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_price_snapshot", nullable = false)
    private BigDecimal unitPriceSnapshot;

    protected BookingLine() {
        // Utilisé par JPA pour relire une ligne.
    }

    BookingLine(Booking booking, BookingPricing.PricedLine line) {
        this.id = UUID.randomUUID();
        this.booking = booking;
        this.ticketTierId = line.ticketTierId();
        this.quantity = line.quantity();
        this.unitPriceSnapshot = line.unitPriceSnapshot();
    }
}