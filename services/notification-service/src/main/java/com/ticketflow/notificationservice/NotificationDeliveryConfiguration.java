package com.ticketflow.notificationservice;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "notification.delivery.enabled", havingValue = "true")
class NotificationDeliveryConfiguration {
    @Bean
    BookingConfirmationDelivery bookingConfirmationDelivery(NotificationRequestRepository requests,
            BookingConfirmationEmailPreparer.RecipientLookup recipients,
            BookingConfirmationDelivery.EmailSender sender, PlatformTransactionManager transactionManager) {
        return new BookingConfirmationDelivery(requests, new BookingConfirmationEmailPreparer(recipients), sender,
                transactionManager);
    }

    @Bean
    BookingConfirmationWorker bookingConfirmationWorker(NotificationRequestRepository requests, BookingConfirmationDelivery delivery) {
        return new BookingConfirmationWorker(requests, delivery, Clock.systemUTC());
    }
}
