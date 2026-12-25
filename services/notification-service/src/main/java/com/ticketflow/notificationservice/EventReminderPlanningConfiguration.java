package com.ticketflow.notificationservice;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        name = "notification.reminders.planning.enabled",
        havingValue = "true"
)
class EventReminderPlanningConfiguration {

    @Bean
    EventReminderPlanningWorker eventReminderPlanningWorker(
            NotificationRequestRepository requests,
            EventReminderRepository reminders,
            BookingNotificationLookup bookings,
            EventNotificationLookup events,
            PlatformTransactionManager manager
    ) {
        return new EventReminderPlanningWorker(
                requests,
                reminders,
                bookings,
                events,
                Clock.systemUTC(),
                manager
        );
    }
}