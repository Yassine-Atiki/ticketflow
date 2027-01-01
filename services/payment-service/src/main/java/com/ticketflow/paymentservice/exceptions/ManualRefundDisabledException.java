package com.ticketflow.paymentservice.exceptions;

public class ManualRefundDisabledException extends RuntimeException {

    public ManualRefundDisabledException() {
        super("Manual refund is disabled until the Booking compensation contract is validated");
    }
}
