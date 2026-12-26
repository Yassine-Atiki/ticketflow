package com.ticketflow.customerservice.exceptions;

public class IncompleteTokenException extends RuntimeException {

    public IncompleteTokenException(String claim) {
        super("The access token has no '" + claim + "' claim: complete the user account");
    }
}
