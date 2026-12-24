package com.ticketflow.notificationservice.dto;

/**
 * Recipient data owned by Customer Service.
 * All four fields are mandatory.
 * Email is never persisted by Notification Service.
 */
public record CustomerRecipientResponse(
        String email,
        Boolean bookingConfirmationEnabled,
        Boolean remindersEnabled,
        Boolean eventChangesEnabled
) {
}