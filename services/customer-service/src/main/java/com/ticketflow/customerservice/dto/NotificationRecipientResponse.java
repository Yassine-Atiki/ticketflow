package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.NotificationChannel;

public record NotificationRecipientResponse(
        String email,
        NotificationChannel notificationChannel,
        boolean bookingConfirmationEnabled,
        boolean remindersEnabled,
        boolean eventChangesEnabled) {
}
