package com.ticketflow.paymentservice.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record RefundRequest(
        @Positive
        @Digits(integer = 10, fraction = 2)
        BigDecimal amount) {
}
