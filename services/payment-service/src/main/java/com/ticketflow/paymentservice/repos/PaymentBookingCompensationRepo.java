package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentBookingCompensation;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentBookingCompensationRepo extends JpaRepository<PaymentBookingCompensation, UUID> {
}
