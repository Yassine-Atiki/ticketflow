package com.ticketflow.paymentservice.exceptions;

public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException() {
        super("Idempotency key is already used for a different payment");
    }
}
