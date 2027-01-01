package com.ticketflow.paymentservice.exceptions;

public class BookingUnavailableException extends RuntimeException {

    public BookingUnavailableException() {
        super("Booking Service is unavailable");
    }

    public BookingUnavailableException(Throwable cause) {
        super("Booking Service is unavailable", cause);
    }
}
