package com.ticketflow.bookingservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.apache.kafka.common.TopicPartition;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
public class BookingKafkaErrorConfiguration {

    @Bean
    @ConditionalOnExpression("${booking.payment-listener.enabled:false} or ${booking.event-cancellation.enabled:false} or ${booking.refund-result.enabled:false}")
    DefaultErrorHandler kafkaErrorHandler(
            KafkaTemplate<Object, Object> kafkaTemplate,

            @Value("${booking.kafka.payment-retry.backoff-ms:1000}")
            long backoffMillis,

            @Value("${booking.kafka.payment-retry.max-attempts:2}")
            long maxAttempts,

            @Value("${booking.kafka.topics.payment-succeeded-dlt:payment.succeeded-dlt}")
            String paymentDlt,

            @Value("${booking.event-cancellation.requested-topic:event.cancellation.requested}")
            String cancellationTopic,

            @Value("${booking.event-cancellation.requested-dlt:event.cancellation.requested-dlt}")
            String cancellationDlt,

            @Value("${booking.kafka.topics.payment-refunded:payment.refunded}")
            String refundedTopic,

            @Value("${booking.kafka.topics.payment-refunded-dlt:payment.refunded-dlt}")
            String refundedDlt,

            @Value("${booking.kafka.topics.payment-refund-failed:payment.refund.failed}")
            String refundFailedTopic,

            @Value("${booking.kafka.topics.payment-refund-failed-dlt:payment.refund.failed-dlt}")
            String refundFailedDlt
    ) {

        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> {

                    String target;

                    if (cancellationTopic.equals(record.topic())) {
                        target = cancellationDlt;

                    } else if (refundedTopic.equals(record.topic())) {
                        target = refundedDlt;

                    } else if (refundFailedTopic.equals(record.topic())) {
                        target = refundFailedDlt;

                    } else {
                        target = paymentDlt;
                    }

                    return new TopicPartition(
                            target,
                            record.partition()
                    );
                }
        );

        recoverer.setFailIfSendResultIsError(true);

        var handler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(backoffMillis, maxAttempts)
        );

        handler.addNotRetryableExceptions(
                IllegalArgumentException.class
        );

        return handler;
    }

    public static DefaultErrorHandler bookingErrorHandler(
            KafkaOperations<Object, Object> kafkaOperations,
            long backoffMillis,
            long maxAttempts,
            String deadLetterTopic
    ) {

        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaOperations,
                (record, exception) -> new TopicPartition(
                        deadLetterTopic,
                        record.partition()
                )
        );

        recoverer.setFailIfSendResultIsError(true);

        var handler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(backoffMillis, maxAttempts)
        );

        handler.addNotRetryableExceptions(
                IllegalArgumentException.class
        );

        return handler;
    }
}