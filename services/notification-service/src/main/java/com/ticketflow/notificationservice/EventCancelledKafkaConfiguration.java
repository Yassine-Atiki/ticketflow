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
        name = "notification.event-cancelled.enabled",
        havingValue = "true"
)
public class EventCancelledKafkaConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> eventCancelledKafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${notification.kafka.topics.event-cancelled:event.cancelled}")
            String sourceTopic,
            @Value("${notification.kafka.topics.event-cancelled-dlt:}")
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
