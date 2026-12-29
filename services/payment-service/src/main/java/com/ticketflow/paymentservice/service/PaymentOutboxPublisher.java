package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.PaymentOutbox;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "payment.outbox-publisher.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentOutboxPublisher {

    private final PaymentOutboxRepo outbox;
    private final KafkaTemplate<String, String> kafka;
    private final String succeededTopic;
    private final String failedTopic;
    private final String refundedTopic;
    private final String refundFailedTopic;

    public PaymentOutboxPublisher(
            PaymentOutboxRepo outbox,
            KafkaTemplate<String, String> kafka,
            @Value("${payment.kafka.topics.payment-succeeded:payment.succeeded}") String succeededTopic,
            @Value("${payment.kafka.topics.payment-failed:payment.failed}") String failedTopic,
            @Value("${payment.kafka.topics.payment-refunded:payment.refunded}") String refundedTopic,
            @Value("${payment.kafka.topics.payment-refund-failed:payment.refund.failed}") String refundFailedTopic) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.succeededTopic = succeededTopic;
        this.failedTopic = failedTopic;
        this.refundedTopic = refundedTopic;
        this.refundFailedTopic = refundFailedTopic;
    }

    @Scheduled(fixedDelayString = "${payment.outbox-publisher.delay:PT5S}")
    @Transactional
    public void publishNext() {
        PaymentOutbox message = outbox.findFirstByPublishedAtIsNullOrderByCreatedAtAscEventIdAsc()
                .orElse(null);
        if (message == null) {
            return;
        }
        String topic = topicFor(message.getEventType());
        try {
            kafka.send(topic, message.getBookingId().toString(), message.getPayload())
                    .get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Kafka publication interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("Kafka did not acknowledge the payment event", ex);
        }
        message.markPublished();
    }

    private String topicFor(String eventType) {
        return switch (eventType) {
            case "PaymentSucceeded" -> succeededTopic;
            case "PaymentFailed" -> failedTopic;
            case "PaymentRefunded" -> refundedTopic;
            case "PaymentRefundFailed" -> refundFailedTopic;
            default -> throw new IllegalStateException("Unknown payment event type " + eventType);
        };
    }
}
