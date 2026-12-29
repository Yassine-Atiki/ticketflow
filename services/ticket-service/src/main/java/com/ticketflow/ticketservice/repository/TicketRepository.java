package com.ticketflow.ticketservice.repository;

import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

import java.time.Instant;

import java.util.List;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    Page<Ticket> findByOwnerSubject(String ownerSubject, Pageable pageable);

    Page<Ticket> findByOwnerSubjectAndStatus(String ownerSubject, TicketStatus status, Pageable pageable);

    List<Ticket> findByOwnerSubject(String ownerSubject);

    List<Ticket> findByBookingId(UUID bookingId);

    @Modifying
    @Query(value = """
            UPDATE public.tickets SET status = 'CANCELLED', version = COALESCE(version, 0) + 1
            WHERE booking_id = :bookingId AND status = 'ISSUED'
            """, nativeQuery = true)
    void cancelIssuedByBookingId(@Param("bookingId") UUID bookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Ticket> findByIdAndOwnerSubject(UUID id, String ownerSubject);

    Optional<Ticket> findByControlCodeFingerprint(String fingerprint);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Ticket t where t.controlCodeFingerprint = :fingerprint")
    Optional<Ticket> findForCheckIn(@Param("fingerprint") String fingerprint);

    boolean existsByBookingIdAndBookingLineIdAndUnitIndex(
            UUID bookingId,
            UUID bookingLineId,
            int unitIndex
    );
    @Modifying
    @Query(value = """
        INSERT INTO tickets
            (id, booking_id, booking_line_id, unit_index,
             owner_subject, event_id, status, issued_at, version, control_code_encrypted, control_code_fingerprint)
        VALUES
            (:id, :bookingId, :bookingLineId, :unitIndex,
             :ownerSubject, :eventId, 'ISSUED', :issuedAt, 0, :encryptedControlCode, :controlCodeFingerprint)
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
            @Param("issuedAt") Instant issuedAt,
            @Param("encryptedControlCode") String encryptedControlCode,
            @Param("controlCodeFingerprint") String controlCodeFingerprint
    );
}
