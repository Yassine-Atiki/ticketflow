package com.ticketflow.notificationservice;

import org.apache.kafka.common.TopicPartition;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

final class NotificationKafkaSupport {

    private NotificationKafkaSupport() {}

    static ConcurrentKafkaListenerContainerFactory<String, String> createFactory(
            ConsumerFactory<String, String> consumerFactory,
            KafkaTemplate<String, String> kafkaTemplate,
            String sourceTopic,
            String configuredDlt,
            long backoffMillis,
            long maxRetries
    ) {

        if (backoffMillis < 0 || maxRetries < 0) {
            throw new IllegalArgumentException(
                    "Invalid Kafka retry configuration"
            );
        }

        String dltTopic = configuredDlt.isBlank()
                ? sourceTopic + ".DLT"
                : configuredDlt;

        if (sourceTopic.equals(dltTopic)) {
            throw new IllegalArgumentException(
                    "Kafka DLT must differ from source topic"
            );
        }

        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) ->
                        new TopicPartition(dltTopic, -1)
        );

        recoverer.setFailIfSendResultIsError(true);

        var errorHandler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(backoffMillis, maxRetries)
        );

        errorHandler.addNotRetryableExceptions(
                IllegalArgumentException.class
        );

        errorHandler.setRetryListeners(
                (record, failure, deliveryAttempt) ->
                        LoggerFactory.getLogger(NotificationKafkaSupport.class)
                                .warn(
                                        "Kafka delivery failed: topic={}, partition={}, offset={}, attempt={}, error={}",
                                        record.topic(),
                                        record.partition(),
                                        record.offset(),
                                        deliveryAttempt,
                                        failure.getClass().getSimpleName()
                                )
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
