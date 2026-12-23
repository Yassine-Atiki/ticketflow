package com.ticketflow.bookingservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.apache.kafka.common.TopicPartition;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Politique d'erreur du consommateur Kafka de Booking.
 *
 * <p>Reprise borne (delai et nombre de tentatives configurables), puis publication
 * du message original, avec ses en-tetes et ses identifiants, vers le topic de
 * lettres mortes {@code booking.kafka.topics.payment-succeeded-dlt}. L'offset
 * n'est valide qu'apres une publication DLT confirme par le broker
 * ({@code setFailIfSendResultIsError(true)}) : un echec de publication laisse le
 * message non acquitte et donc rement livrable.</p>
 */
@Configuration(proxyBeanMethods = false)
public class BookingKafkaErrorConfiguration {

    @Bean
    @ConditionalOnBean(KafkaTemplate.class)
    DefaultErrorHandler kafkaErrorHandler(
            KafkaTemplate<Object, Object> kafkaTemplate,
            @Value("${booking.kafka.payment-retry.backoff-ms:1000}") long backoffMillis,
            @Value("${booking.kafka.payment-retry.max-attempts:2}") long maxAttempts,
            @Value("${booking.kafka.topics.payment-succeeded-dlt:payment.succeeded-dlt}") String deadLetterTopic
    ) {
        return bookingErrorHandler(kafkaTemplate, backoffMillis, maxAttempts, deadLetterTopic);
    }

    public static DefaultErrorHandler bookingErrorHandler(
            KafkaOperations<Object, Object> kafkaOperations,
            long backoffMillis,
            long maxAttempts,
            String deadLetterTopic
    ) {
        var recoverer = new DeadLetterPublishingRecoverer(
                kafkaOperations,
                (record, exception) -> new TopicPartition(deadLetterTopic, record.partition())
        );
        recoverer.setFailIfSendResultIsError(true);

        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(backoffMillis, maxAttempts));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}
