package com.ticketflow.customerservice.dto;

import com.ticketflow.customerservice.entities.NotificationChannel;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** The three email options are optional: an absent value keeps the current choice. */
public record PreferencesRequest(
        @NotNull @Pattern(regexp = "fr|en|ar") String language,
        @NotNull NotificationChannel notificationChannel,
        Boolean bookingConfirmationEnabled,
        Boolean remindersEnabled,
        Boolean eventChangesEnabled) {

    public PreferencesRequest(String language, NotificationChannel notificationChannel) {
        this(language, notificationChannel, null, null, null);
    }
}
