package com.ticketflow.customerservice.exceptions;

public class CustomerAccessDeniedException extends RuntimeException {

    public CustomerAccessDeniedException() {
        super("Access to this customer is not allowed");
    }
}
