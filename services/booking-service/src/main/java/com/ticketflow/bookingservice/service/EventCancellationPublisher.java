package com.ticketflow.bookingservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(
        name = "booking.event-cancellation.enabled",
        havingValue = "true"
)
public class EventCancellationPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public EventCancellationPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            @Value("${booking.event-cancellation.completed-topic:booking.event-cancellation.completed}")
            String topic
    ) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(
        fixedDelayString = "${booking.event-cancellation.publisher-delay:PT5S}"
    )
    @Transactional
    public void publishPending() {

        var messages = jdbc.query("""
                SELECT event_id,
                       aggregate_id,
                       payload::text AS payload
                FROM booking_event_cancellation_outbox
                WHERE published_at IS NULL
                  AND event_type =
                      'BookingEventCancellationCompleted'
                ORDER BY created_at, event_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """,
                (row, index) -> new OutboxMessage(
                        row.getObject("event_id", UUID.class),
                        row.getObject("aggregate_id", UUID.class),
                        row.getString("payload")
                )
        );

        if (messages.isEmpty()) {
            return;
        }

        var message = messages.getFirst();

        try {
            kafka.send(
                    topic,
                    message.aggregateId().toString(),
                    message.payload()
            ).get(5, TimeUnit.SECONDS);

        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Kafka publication interrupted",
                    error
            );

        } catch (Exception error) {
            throw new IllegalStateException(
                    "Cancellation publication failed",
                    error
            );
        }

        jdbc.update("""
                UPDATE booking_event_cancellation_outbox
                SET published_at = CURRENT_TIMESTAMP
                WHERE event_id = ?
                  AND published_at IS NULL
                """,
                message.eventId()
        );
    }

    private record OutboxMessage(
            UUID eventId,
            UUID aggregateId,
            String payload
    ) {}
}