package com.ticketflow.customerservice.exceptions;

public class AccountLinkConflictException extends RuntimeException {

    public AccountLinkConflictException() {
        super("This account cannot be linked automatically to an existing customer profile");
    }
}
