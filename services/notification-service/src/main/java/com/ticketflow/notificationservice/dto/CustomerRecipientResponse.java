package com.ticketflow.notificationservice.dto;

/** Recipient data owned by Customer Service; email is never persisted by Notification Service.
 *  Both fields are mandatory: an absent preference is an incomplete contract response. */
public record CustomerRecipientResponse(
        String email,
        Boolean bookingConfirmationEnabled
) {
}
