package com.ticketflow.ticketservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tickets")
public class Ticket {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID bookingId;

    @Column
    private UUID bookingLineId;

    @Column(nullable = false)
    private String ownerSubject;

    @Column
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TicketStatus status;

    @Column(nullable = false)
    private Instant issuedAt;

    @Version
    private Long version;

    protected Ticket() {

    }

    public Ticket(
            UUID id,
            UUID bookingId,
            UUID bookingLineId,
            String ownerSubject,
            UUID eventId,
            TicketStatus status,
            Instant issuedAt
    ) {
        this.id = id;
        this.bookingId = bookingId;
        this.bookingLineId = bookingLineId;
        this.ownerSubject = ownerSubject;
        this.eventId = eventId;
        this.status = status;
        this.issuedAt = issuedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBookingId() {
        return bookingId;
    }

    public UUID getBookingLineId() {
        return bookingLineId;
    }

    public String getOwnerSubject() {
        return ownerSubject;
    }

    public UUID getEventId() {
        return eventId;
    }

    public TicketStatus getStatus() {
        return status;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Long getVersion() {
        return version;
    }
}