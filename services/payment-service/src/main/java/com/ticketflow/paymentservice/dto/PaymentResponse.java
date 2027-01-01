package com.ticketflow.paymentservice.dto;

import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(
        UUID id,
        UUID bookingId,
        String payerName,
        BigDecimal amount,
        BigDecimal refundedAmount,
        String currency,
        PaymentStatus status,
        String provider,
        boolean simulated,
        Instant createdAt,
        Instant updatedAt) {

    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getBookingId(),
                payment.getPayerName(),
                payment.getAmount(),
                payment.getRefundedAmount() == null ? BigDecimal.ZERO.setScale(2) : payment.getRefundedAmount(),
                payment.getCurrency(),
                payment.getStatus(),
                payment.getProvider(),
                true,
                payment.getCreatedAt(),
                payment.getUpdatedAt());
    }
}
