package com.ticketflow.notificationservice.dto;

/**
 * Recipient data owned by Customer Service.
 * Notification channel and preferences must be explicit.
 * Email is required when EMAIL is the selected channel.
 * Email is never persisted by Notification Service.
 */
public record CustomerRecipientResponse(
        String email,
        Boolean bookingConfirmationEnabled,
        Boolean remindersEnabled,
        Boolean eventChangesEnabled,
        String notificationChannel
) {
}
