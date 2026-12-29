package com.ticketflow.bookingservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(
        name = "booking.confirmation-publisher.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class BookingConfirmedPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final String expiredTopic;
    private final String createdTopic;
    private final String cancelledTopic;
    private final String refundRequestedTopic;

    @org.springframework.beans.factory.annotation.Autowired
    public BookingConfirmedPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            @Value("${booking.kafka.topics.booking-confirmed:booking.confirmed}")
            String topic,
            @Value("${booking.kafka.topics.booking-expired:booking.expired}")
            String expiredTopic,
            @Value("${booking.kafka.topics.booking-created:booking.created}")
            String createdTopic,
            @Value("${booking.kafka.topics.booking-cancelled:booking.cancelled}")
                    String cancelledTopic
    ) {
        this(jdbc, kafka, topic, expiredTopic, createdTopic, cancelledTopic, "payment.refund.requested");
    }

    public BookingConfirmedPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            String topic,
            String expiredTopic,
            String createdTopic,
            String cancelledTopic,
            String refundRequestedTopic
    ) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
        this.expiredTopic = expiredTopic;
        this.createdTopic = createdTopic;
        this.cancelledTopic = cancelledTopic;
        this.refundRequestedTopic = refundRequestedTopic;
    }

    @Scheduled(fixedDelayString = "${booking.confirmation-publisher.delay:PT5S}")
    @Transactional
    public void publishNext() {
        publishNextOfType("BookingConfirmed", topic);
    }

    @Scheduled(fixedDelayString = "${booking.confirmation-publisher.delay:PT5S}")
    @Transactional
    public void publishNextExpired() {
        publishNextOfType("BookingExpired", expiredTopic);
    }


    @Scheduled(fixedDelayString = "${booking.confirmation-publisher.delay:PT5S}")
    @Transactional
    public void publishNextCreated() {
        publishNextOfType("BookingCreated", createdTopic);
    }

    @Scheduled(fixedDelayString = "${booking.confirmation-publisher.delay:PT5S}")
    @Transactional
    public void publishNextCancelled() {
        publishNextOfType("BookingCancelled", cancelledTopic);
    }

    @Scheduled(fixedDelayString = "${booking.confirmation-publisher.delay:PT5S}")
    @Transactional
    public void publishNextRefundRequested() {
        publishNextOfType("PaymentRefundRequested", refundRequestedTopic);
    }

    private void publishNextOfType(String eventType, String targetTopic) {
        var pending = jdbc.query("""
                SELECT event_id, booking_id, payload::text AS message
                FROM booking_outbox
                WHERE published_at IS NULL AND event_type = ?
                ORDER BY created_at, event_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """, (row, rowNumber) -> new PendingMessage(
                row.getObject("event_id", UUID.class),
                row.getObject("booking_id", UUID.class),
                row.getString("message")
        ), eventType);

        if (pending.isEmpty()) {
            return;
        }

        var message = pending.getFirst();

        try {
            kafka.send(targetTopic, message.bookingId().toString(), message.json())
                    .get(5, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Publication Kafka interrompue.", error);
        } catch (ExecutionException | TimeoutException error) {
            throw new IllegalStateException("Kafka n'a pas confirmé la publication.", error);
        }

        jdbc.update("""
                UPDATE booking_outbox
                SET published_at = CURRENT_TIMESTAMP
                WHERE event_id = ?
                """, message.eventId());
    }

    private record PendingMessage(UUID eventId, UUID bookingId, String json) {}
}