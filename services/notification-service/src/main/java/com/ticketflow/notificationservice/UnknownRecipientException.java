package com.ticketflow.notificationservice;

/** Terminal outcome: the customer is definitively unknown (Customer Service answered 404). */
class UnknownRecipientException extends IllegalStateException {
    UnknownRecipientException(String message) {
        super(message);
    }
}
