package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentRepo extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    List<Payment> findByBookingIdOrderByCreatedAtDesc(UUID bookingId);

    List<Payment> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Payment> findByCustomerIdAndBookingIdOrderByCreatedAtDesc(UUID customerId, UUID bookingId);

    List<Payment> findAllByOrderByCreatedAtDesc();

    boolean existsByBookingIdAndStatusIn(UUID bookingId, Collection<PaymentStatus> statuses);

    Optional<Payment> findByActiveBookingId(UUID activeBookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.bookingId = :bookingId order by p.createdAt desc")
    List<Payment> findByBookingIdForUpdate(@Param("bookingId") UUID bookingId);
}
