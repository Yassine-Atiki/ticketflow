package com.ticketflow.eventservice.messaging;

import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "event.cancellation.enabled", havingValue = "true")
class EventCancellationKafkaConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> bookingCancellationListenerFactory(
            ConsumerFactory<String, String> consumerFactory,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${event.kafka.topics.booking-cancellation-completed-dlt:"
                    + "booking.event-cancellation.completed.DLT}") String deadLetterTopic,
            @Value("${event.kafka.cancellation.retry-delay-ms:3000}") long retryDelayMs,
            @Value("${event.kafka.cancellation.max-retries:3}") long maxRetries
    ) {
        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, error) -> new TopicPartition(deadLetterTopic, -1)
        );
        recoverer.setFailIfSendResultIsError(true);

        var errorHandler = new DefaultErrorHandler(
                recoverer, new FixedBackOff(retryDelayMs, maxRetries)
        );
        errorHandler.addNotRetryableExceptions(
                IllegalArgumentException.class,
                JacksonException.class
        );

        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumerFactory);
        factory.setCommonErrorHandler(errorHandler);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        return factory;
    }
}