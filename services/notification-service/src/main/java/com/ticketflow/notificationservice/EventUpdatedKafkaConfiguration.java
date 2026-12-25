package com.ticketflow.notificationservice;

import org.apache.kafka.common.TopicPartition;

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

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "notification.event-updated.enabled",
        havingValue = "true"
)
public class EventUpdatedKafkaConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String>
            eventUpdatedKafkaListenerContainerFactory(
                    ConsumerFactory<String, String> consumerFactory,
                    KafkaTemplate<String, String> kafkaTemplate
            ) {

        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) ->
                        new TopicPartition(
                                record.topic() + ".DLT",
                                -1
                        )
        );

        recoverer.setFailIfSendResultIsError(true);

        var errorHandler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(3000L, 3L)
        );

        errorHandler.setRetryListeners(
                (record, failure, deliveryAttempt) ->
                    org.slf4j.LoggerFactory.getLogger(EventUpdatedKafkaConfiguration.class)
                        .warn(
                            "Kafka delivery failed: topic={}, partition={}, offset={}, attempt={}, error={}",
                            record.topic(),
                            record.partition(),
                            record.offset(),
                            deliveryAttempt,
                            failure.getClass().getSimpleName()
                        )
        );
        errorHandler.addNotRetryableExceptions(
                IllegalArgumentException.class
        );

        var factory =
                new ConcurrentKafkaListenerContainerFactory<String, String>();

        factory.setConsumerFactory(consumerFactory);
        factory.setCommonErrorHandler(errorHandler);

        factory.getContainerProperties().setAckMode(
                ContainerProperties.AckMode.RECORD
        );

        return factory;
    }
}