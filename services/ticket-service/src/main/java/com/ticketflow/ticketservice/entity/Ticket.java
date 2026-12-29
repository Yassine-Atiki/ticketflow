package com.ticketflow.ticketservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "tickets",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_ticket_booking_line_unit",
                columnNames = {"booking_id", "booking_line_id", "unit_index"}
        )
)
public class Ticket {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID bookingId;

    @Column(nullable = false)
    private UUID bookingLineId;

    @Column(nullable = false)
    private int unitIndex;

    @Column(nullable = false)
    private String ownerSubject;

    @Column
    private UUID eventId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TicketStatus status;

    @Column(nullable = false)
    private Instant issuedAt;

    @Column
    private Instant usedAt;

    @Column(name = "control_code_encrypted")
    private String encryptedControlCode;

    @Column(name = "control_code_fingerprint", length = 64)
    private String controlCodeFingerprint;

    @Version
    private Long version;

    protected Ticket() {

    }

    public Ticket(
            UUID id,
            UUID bookingId,
            UUID bookingLineId,
            int unitIndex,
            String ownerSubject,
            UUID eventId,
            TicketStatus status,
            Instant issuedAt
    ) {
        this.id = id;
        this.bookingId = bookingId;
        this.bookingLineId = bookingLineId;
        this.unitIndex = unitIndex;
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
    public int getUnitIndex() {
        return unitIndex;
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

    public Instant getUsedAt() {
        return usedAt;
    }

    public void markUsed(Instant usedAt) {
        if (status != TicketStatus.ISSUED) {
            throw new IllegalStateException("Seul un billet émis peut être utilisé");
        }
        this.usedAt = java.util.Objects.requireNonNull(usedAt);
        this.status = TicketStatus.USED;
    }

    public void cancel() {
        if (status == TicketStatus.CANCELLED) {
            return;
        }
        if (status != TicketStatus.ISSUED) {
            throw new IllegalStateException("Seul un billet émis peut être annulé");
        }
        this.status = TicketStatus.CANCELLED;
    }

    public Long getVersion() {
        return version;
    }

    public String getEncryptedControlCode() {
        return encryptedControlCode;
    }

    public void setEncryptedControlCode(String encryptedControlCode) {
        this.encryptedControlCode = encryptedControlCode;
    }

    public void setControlCodeFingerprint(String controlCodeFingerprint) {
        this.controlCodeFingerprint = controlCodeFingerprint;
    }
}
