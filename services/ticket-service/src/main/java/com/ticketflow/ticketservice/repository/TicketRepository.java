package com.ticketflow.ticketservice.repository;

import com.ticketflow.ticketservice.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

import java.util.List;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    List<Ticket> findByOwnerSubject(String ownerSubject);

    List<Ticket> findByBookingId(UUID bookingId);

    boolean existsByBookingIdAndBookingLineIdAndUnitIndex(
            UUID bookingId,
            UUID bookingLineId,
            int unitIndex
    );
    @Modifying
    @Query(value = """
        INSERT INTO tickets
            (id, booking_id, booking_line_id, unit_index,
             owner_subject, event_id, status, issued_at, version)
        VALUES
            (:id, :bookingId, :bookingLineId, :unitIndex,
             :ownerSubject, :eventId, 'ISSUED', :issuedAt, 0)
        ON CONFLICT ON CONSTRAINT uk_ticket_booking_line_unit
        DO NOTHING
        """, nativeQuery = true)
    int insertTicketIfAbsent(
            @Param("id") UUID id,
            @Param("bookingId") UUID bookingId,
            @Param("bookingLineId") UUID bookingLineId,
            @Param("unitIndex") int unitIndex,
            @Param("ownerSubject") String ownerSubject,
            @Param("eventId") UUID eventId,
            @Param("issuedAt") Instant issuedAt
    );
}