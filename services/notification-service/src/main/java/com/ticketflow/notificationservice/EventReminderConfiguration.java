package com.ticketflow.notificationservice;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "notification.reminders.enabled", havingValue = "true")
class EventReminderConfiguration {
    @Bean
    EventReminderWorker eventReminderWorker(EventReminderRepository repository, EventReminderWorker.ContextLookup lookup,
                                          BookingConfirmationDelivery.EmailSender sender, PlatformTransactionManager manager) {
        return new EventReminderWorker(repository, lookup, sender, Clock.systemUTC(), manager);
    }
}
