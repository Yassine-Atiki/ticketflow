package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentRefundOperation;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRefundOperationRepo extends JpaRepository<PaymentRefundOperation, UUID> {

    Optional<PaymentRefundOperation> findByIdempotencyKey(String idempotencyKey);
}
