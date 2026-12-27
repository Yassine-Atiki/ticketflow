package com.ticketflow.notificationservice;

public enum NotificationChannel {
    EMAIL,
    TELEGRAM;

    public static NotificationChannel fromContract(String value) {

        if ("EMAIL".equals(value)) {
            return EMAIL;
        }

        if ("TELEGRAM".equals(value)) {
            return TELEGRAM;
        }

        throw new IllegalStateException(
                "Customer notification channel is missing or unsupported"
        );
    }
}
