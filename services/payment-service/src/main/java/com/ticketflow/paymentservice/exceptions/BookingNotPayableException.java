package com.ticketflow.paymentservice.exceptions;

public class BookingNotPayableException extends RuntimeException {

    public BookingNotPayableException(String message) {
        super(message);
    }
}
