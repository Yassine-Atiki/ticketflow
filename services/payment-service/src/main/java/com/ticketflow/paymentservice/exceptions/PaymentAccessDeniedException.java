package com.ticketflow.paymentservice.exceptions;

public class PaymentAccessDeniedException extends RuntimeException {

    public PaymentAccessDeniedException() {
        super("Payment belongs to another customer");
    }
}
