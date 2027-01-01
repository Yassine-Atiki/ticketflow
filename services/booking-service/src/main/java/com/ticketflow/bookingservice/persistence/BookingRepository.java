package com.ticketflow.bookingservice.persistence;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.time.Instant;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    @EntityGraph(attributePaths = "lines")
    Optional<Booking> findByCustomerIdAndIdempotencyKey(
            UUID customerId, String idempotencyKey
    );

    Page<Booking> findAllByCustomerId(UUID customerId, Pageable pageable);

    Page<Booking> findAllByCustomerIdAndStatus(
            UUID customerId, String status, Pageable pageable
    );

    Page<Booking> findAllByStatusAndExpiresAtLessThanEqual(
            String status,
            Instant cutoff,
            Pageable pageable
    );

    Page<Booking> findAllByEventIdAndStatus(UUID eventId, String status, Pageable pageable);

    @EntityGraph(attributePaths = "lines")
    Optional<Booking> findByIdAndCustomerId(UUID id, UUID customerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("""
        UPDATE Booking b
        SET b.status = 'EXPIRED',
            b.updatedAt = :cutoff,
            b.version = b.version + 1
        WHERE b.id = :id
          AND b.status = 'PENDING_PAYMENT'
          AND b.expiresAt <= :cutoff
        """)
    int expireIfDue(@Param("id") UUID id, @Param("cutoff") Instant cutoff);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("""
        UPDATE Booking b
        SET b.status = 'CONFIRMED',
            b.paymentReference = :paymentReference,
            b.updatedAt = :confirmedAt,
            b.version = b.version + 1
        WHERE b.id = :id
          AND b.status = 'PENDING_PAYMENT'
          AND b.expiresAt > :confirmedAt
        """)
    int confirmIfPendingAndNotExpired(
            @Param("id") UUID id,
            @Param("paymentReference") String paymentReference,
            @Param("confirmedAt") Instant confirmedAt
    );


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("""
        UPDATE Booking b
        SET b.status = 'CANCELLED',
            b.cancelReason = :reason,
            b.updatedAt = :cancelledAt,
            b.version = b.version + 1
        WHERE b.id = :id
          AND b.customerId = :customerId
          AND b.status = 'PENDING_PAYMENT'
        """)
    int cancelPendingBooking(
            @Param("id") UUID id,
            @Param("customerId") UUID customerId,
            @Param("reason") String reason,
            @Param("cancelledAt") Instant cancelledAt
    );

    @Modifying
    @Query(value = """
        INSERT INTO booking_outbox
            (event_id, booking_id, event_type, payload, created_at)
        SELECT CAST(:messageId AS UUID), b.id, 'BookingCreated',
               jsonb_build_object(
                   'eventId', CAST(:messageId AS UUID),
                   'eventType', 'BookingCreated',
                   'schemaVersion', 1,
                   'occurredAt', b.created_at,
                   'aggregateId', b.id,
                   'correlationId', CAST(b.id AS TEXT),
                   'payload', jsonb_build_object(
                       'bookingId', b.id,
                       'customerId', b.customer_id,
                       'eventId', b.event_id,
                       'status', b.status,
                       'totalAmount', b.total_amount,
                       'currency', b.currency,
                       'expiresAt', b.expires_at
                   )
               ),
               b.created_at
        FROM booking b
        WHERE b.id = :bookingId
        """, nativeQuery = true)
    void enqueueBookingCreated(
            @Param("bookingId") UUID bookingId,
            @Param("messageId") UUID messageId
    );
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("""
    SELECT b FROM Booking b
    WHERE b.id = :bookingId
    """)
Optional<Booking> findByIdForUpdate(
        @Param("bookingId") UUID bookingId
);

@Modifying(flushAutomatically = true, clearAutomatically = true)
@Transactional
@Query("""
    UPDATE Booking b
    SET b.status = 'CANCELLED',
        b.cancelReason = :reason,
        b.updatedAt = :cancelledAt,
        b.version = b.version + 1
    WHERE b.id = :bookingId
      AND b.eventId = :eventId
      AND b.status IN ('PENDING_PAYMENT', 'CONFIRMED')
    """)
int cancelForEvent(
        @Param("bookingId") UUID bookingId,
        @Param("eventId") UUID eventId,
        @Param("reason") String reason,
        @Param("cancelledAt") Instant cancelledAt
);
}
