package com.ticketflow.eventservice.persistence;

import com.ticketflow.eventservice.dto.CapacityResponse;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "capacity_reservation")
public class CapacityReservation {

    @Id
    @Column(name = "booking_id")
    private UUID bookingId;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(nullable = false)
    private boolean released;

    @ElementCollection
    @CollectionTable(name = "capacity_reservation_line",
            joinColumns = @JoinColumn(name = "booking_id"))
    @OrderColumn(name = "line_index")
    private List<ReservedLine> lines = new ArrayList<>();

    protected CapacityReservation() {
    }

    public CapacityReservation(UUID bookingId, UUID eventId, List<CapacityResponse.Line> reserved) {
        this.bookingId = bookingId;
        this.eventId = eventId;
        for (var line : reserved) {
            lines.add(new ReservedLine(line.ticketTierId(), line.quantity(), line.availableCapacity()));
        }
    }

    public static CapacityReservation releasedWithoutHold(UUID bookingId, UUID eventId) {
        var reservation = new CapacityReservation(bookingId, eventId, List.of());
        reservation.released = true;
        return reservation;
    }

    public UUID getEventId() {
        return eventId;
    }

    public boolean isReleased() {
        return released;
    }

    public void release(List<TicketTier> tiers) {
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var tier = tiers.get(i);
            tier.restore(line.quantity);
            line.releasedCapacity = tier.getAvailableCapacity();
        }
        released = true;
    }

    public CapacityResponse response() {
        return new CapacityResponse(bookingId, eventId, released ? "RELEASED" : "RESERVED",
                lines.stream().map(line -> new CapacityResponse.Line(
                        line.ticketTierId, line.quantity,
                        released ? line.releasedCapacity : line.reservedCapacity
                )).toList());
    }

    @Embeddable
    public static class ReservedLine {

        @Column(name = "ticket_tier_id", nullable = false)
        private UUID ticketTierId;

        @Column(nullable = false)
        private int quantity;

        @Column(name = "reserved_capacity", nullable = false)
        private int reservedCapacity;

        @Column(name = "released_capacity")
        private Integer releasedCapacity;

        protected ReservedLine() {
        }

        ReservedLine(UUID ticketTierId, int quantity, int reservedCapacity) {
            this.ticketTierId = ticketTierId;
            this.quantity = quantity;
            this.reservedCapacity = reservedCapacity;
        }
    }
}