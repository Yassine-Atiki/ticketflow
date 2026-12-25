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

/**
 * Kafka listener container factory for the {@code event.cancelled} topic.
 *
 * <p>Mirrors {@link EventUpdatedKafkaConfiguration}: same retry strategy
 * (3 attempts × 3 s back-off), same DLT target ({@code event.cancelled.DLT}),
 * same {@code AckMode.RECORD} so offset is committed only after successful
 * processing or confirmed DLT publication.</p>
 *
 * <p>Non-retryable exceptions ({@link IllegalArgumentException}) go directly
 * to the DLT. All other exceptions are retried up to three times before
 * being forwarded to the DLT.</p>
 *
 * <p>{@link EventCancelledProcessor.CancellationStillPendingException} is retryable
 * (Booking saga not yet COMPLETED) — it is intentionally NOT added to the
 * non-retryable list so the error handler retries the message.</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "notification.event-cancelled.enabled",
        havingValue = "true"
)
public class EventCancelledKafkaConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String>
            eventCancelledKafkaListenerContainerFactory(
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
                    org.slf4j.LoggerFactory.getLogger(EventCancelledKafkaConfiguration.class)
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
