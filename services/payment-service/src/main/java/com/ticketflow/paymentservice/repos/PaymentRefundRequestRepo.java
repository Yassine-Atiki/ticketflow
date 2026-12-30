package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.entities.RefundRequestStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRefundRequestRepo extends JpaRepository<PaymentRefundRequest, UUID> {

    List<PaymentRefundRequest> findByBookingIdAndStatus(UUID bookingId, RefundRequestStatus status);
}
