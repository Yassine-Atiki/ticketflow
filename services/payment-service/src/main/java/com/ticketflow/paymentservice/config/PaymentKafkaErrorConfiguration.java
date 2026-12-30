package com.ticketflow.paymentservice.config;

import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
public class PaymentKafkaErrorConfiguration {

    @Bean
    @ConditionalOnProperty(name = "payment.kafka.error-handler.enabled", havingValue = "true", matchIfMissing = true)
    DefaultErrorHandler paymentKafkaErrorHandler(
            KafkaTemplate<Object, Object> kafkaTemplate,
            @Value("${payment.kafka.refund-retry.backoff-ms:1000}") long backoffMillis,
            @Value("${payment.kafka.refund-retry.max-attempts:2}") long maxAttempts,
            @Value("${payment.kafka.topics.payment-refund-requested-dlt:payment.refund.requested-dlt}")
            String refundRequestedDlt,
            @Value("${payment.kafka.topics.booking-cancelled-dlt:booking.cancelled-dlt}")
            String bookingCancelledDlt,
            @Value("${payment.kafka.topics.booking-expired-dlt:booking.expired-dlt}")
            String bookingExpiredDlt) {
        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(
                        dltTopic(record.topic(), refundRequestedDlt, bookingCancelledDlt, bookingExpiredDlt),
                        record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(backoffMillis, maxAttempts));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }

    private static String dltTopic(
            String topic, String refundRequestedDlt, String bookingCancelledDlt, String bookingExpiredDlt
    ) {
        if (topic != null && topic.startsWith("booking.cancelled")) {
            return bookingCancelledDlt;
        }
        if (topic != null && topic.startsWith("booking.expired")) {
            return bookingExpiredDlt;
        }
        return refundRequestedDlt;
    }
}
