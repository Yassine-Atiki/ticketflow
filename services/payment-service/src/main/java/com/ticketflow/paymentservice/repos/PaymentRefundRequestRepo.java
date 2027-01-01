package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.entities.RefundRequestStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRefundRequestRepo extends JpaRepository<PaymentRefundRequest, UUID> {

    List<PaymentRefundRequest> findByBookingId(UUID bookingId);

    List<PaymentRefundRequest> findByBookingIdAndStatus(UUID bookingId, RefundRequestStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PaymentRefundRequest r where r.requestId = :requestId")
    Optional<PaymentRefundRequest> findByIdForUpdate(@Param("requestId") UUID requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from PaymentRefundRequest r
            where r.bookingId = :bookingId and r.status = :status
            """)
    List<PaymentRefundRequest> findByBookingIdAndStatusForUpdate(
            @Param("bookingId") UUID bookingId,
            @Param("status") RefundRequestStatus status);
}
