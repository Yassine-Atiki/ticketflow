package com.ticketflow.notificationservice;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "notification.booking-listener.enabled",
        havingValue = "true"
)
public class BookingConfirmedKafkaConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> bookingConfirmedKafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${notification.kafka.topics.booking-confirmed:booking.confirmed}")
            String sourceTopic,
            @Value("${notification.kafka.topics.booking-confirmed-dlt:}")
            String dltTopic,
            @Value("${notification.kafka.retry.backoff-ms:3000}")
            long backoffMillis,
            @Value("${notification.kafka.retry.max-retries:3}")
            long maxRetries
    ) {
        return NotificationKafkaSupport.createFactory(
                consumerFactory,
                kafkaTemplate,
                sourceTopic,
                dltTopic,
                backoffMillis,
                maxRetries
        );
    }
}
