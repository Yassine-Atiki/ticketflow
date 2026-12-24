package com.ticketflow.customerservice.dto;

public record NotificationRecipientResponse(
        String email,
        boolean bookingConfirmationEnabled,
        boolean remindersEnabled,
        boolean eventChangesEnabled) {
}
