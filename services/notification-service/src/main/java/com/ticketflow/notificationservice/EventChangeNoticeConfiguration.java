package com.ticketflow.notificationservice;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "notification.changes.enabled", havingValue = "true")
class EventChangeNoticeConfiguration {
    @Bean
    EventChangeNoticeWorker eventChangeNoticeWorker(EventChangeNoticeRepository repository,
            EventChangeNoticeWorker.ContextLookup lookup, BookingConfirmationDelivery.EmailSender sender,
            PlatformTransactionManager manager) {
        return new EventChangeNoticeWorker(repository, lookup, sender, Clock.systemUTC(), manager);
    }
}
