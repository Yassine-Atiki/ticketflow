package com.ticketflow.eventservice.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "ticket_tier")
public class TicketTier {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private BigDecimal price;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "total_capacity", nullable = false)
    private int totalCapacity;

    @Column(name = "available_capacity", nullable = false)
    private int availableCapacity;

    @Version
    @Column(nullable = false)
    private long version;

    protected TicketTier() {
        // Constructeur utilisé par JPA.
    }

    public TicketTier(Event event, String name, BigDecimal price,
                      String currency, int totalCapacity) {
        this.id = UUID.randomUUID();
        this.event = event;
        this.name = name;
        this.price = price;
        this.currency = currency;
        this.totalCapacity = totalCapacity;
        this.availableCapacity = totalCapacity;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public String getCurrency() {
        return currency;
    }

    public int getTotalCapacity() {
        return totalCapacity;
    }

    public int getAvailableCapacity() {
        return availableCapacity;
    }
    public Event getEvent() {
        return event;
    }

    public void updateDraftDetails(
            String name, BigDecimal price, String currency, int totalCapacity
    ) {
        if (!"DRAFT".equals(event.getStatus()) || availableCapacity != this.totalCapacity) {
            throw new IllegalStateException(
                    "Seul un tarif de brouillon sans places engagées peut être modifié."
            );
        }

        this.name = name;
        this.price = price;
        this.currency = currency;
        this.totalCapacity = totalCapacity;
        this.availableCapacity = totalCapacity;
    }


    public void increaseCapacity(int newTotalCapacity) {
        if (newTotalCapacity < totalCapacity) {
            throw new IllegalArgumentException("Capacity cannot decrease.");
        }
        availableCapacity += newTotalCapacity - totalCapacity;
        totalCapacity = newTotalCapacity;
    }

    public void reserve(int quantity) {
        if (quantity <= 0 || quantity > availableCapacity) {
            throw new IllegalArgumentException("Quantité supérieure au stock ou invalide.");
        }

        availableCapacity -= quantity;
    }

    public void restore(int quantity) {
        if (quantity <= 0 || quantity > totalCapacity - availableCapacity) {
            throw new IllegalArgumentException("Quantité à restituer invalide.");
        }

        availableCapacity += quantity;
    }
}
