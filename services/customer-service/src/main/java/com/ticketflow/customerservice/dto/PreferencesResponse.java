package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.CustomerPreferences;
import com.ticketflow.customerservice.entities.NotificationChannel;

public record PreferencesResponse(
        Long customerId,
        String language,
        NotificationChannel notificationChannel,
        boolean bookingConfirmationEnabled,
        boolean remindersEnabled,
        boolean eventChangesEnabled) {

    public static PreferencesResponse from(CustomerPreferences p) {
        return new PreferencesResponse(p.getCustomerId(), p.getLanguage(), p.getNotificationChannel(),
                p.isBookingConfirmationEnabled(), p.isRemindersEnabled(), p.isEventChangesEnabled());
    }

    public static PreferencesResponse defaults(Long customerId) {
        return new PreferencesResponse(customerId, "fr", NotificationChannel.EMAIL,
                CustomerPreferences.DEFAULT_BOOKING_CONFIRMATION,
                CustomerPreferences.DEFAULT_REMINDERS,
                CustomerPreferences.DEFAULT_EVENT_CHANGES);
    }
}
