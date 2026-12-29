package com.ticketflow.eventservice.messaging;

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
        name = "event.outbox.publisher.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class EventOutboxPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final String publishedTopic;
    private final String closedTopic;
    private final String updatedTopic;
    @Value("${event.kafka.topics.cancellation-requested:event.cancellation.requested}")
    private String cancellationRequestedTopic;
    @Value("${event.kafka.topics.cancelled:event.cancelled}")
    private String cancelledTopic;

    public EventOutboxPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            @Value("${event.kafka.topics.published:event.published}") String publishedTopic,
            @Value("${event.kafka.topics.closed:event.closed}") String closedTopic,
            @Value("${event.kafka.topics.updated:event.updated}") String updatedTopic
    ) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.publishedTopic = publishedTopic;
        this.closedTopic = closedTopic;
        this.updatedTopic = updatedTopic;
    }

    @Scheduled(fixedDelayString = "${event.outbox.publisher.delay:PT5S}")
    @Transactional
    public void publishNext() {
        var rows = jdbc.query("""
                SELECT o.event_id, o.aggregate_id, o.event_type,
                       CAST(o.payload AS varchar) AS message
                FROM event_outbox o
                WHERE o.published_at IS NULL
                  AND NOT EXISTS (
                      SELECT 1
                      FROM event_outbox p
                      WHERE p.aggregate_id = o.aggregate_id
                        AND p.published_at IS NULL
                        AND p.sequence_id < o.sequence_id
                  )
                ORDER BY o.sequence_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """,
                (rs, rowNumber) -> new Pending(
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("aggregate_id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("message")
                ));

        if (rows.isEmpty()) {
            return;
        }

        Pending row = rows.getFirst();
        String topic = switch (row.type()) {
            case "EventPublished" -> publishedTopic;
            case "EventClosed" -> closedTopic;
            case "EventUpdated" -> updatedTopic;
            case "EventCancellationRequested" -> cancellationRequestedTopic;
            case "EventCancelled" -> cancelledTopic;
            default -> throw new IllegalStateException("Unknown event type: " + row.type());
        };

        try {
            var confirmation = kafka.send(topic, row.aggregateId().toString(), row.json())
                    .get(5, TimeUnit.SECONDS);

            if (confirmation == null
                    || confirmation.getRecordMetadata() == null
                    || !confirmation.getRecordMetadata().hasOffset()) {
                throw new IllegalStateException("Kafka did not return a broker offset");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Kafka send interrupted", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not confirm publication", e);
        }

        jdbc.update("""
                UPDATE event_outbox
                SET published_at = CURRENT_TIMESTAMP
                WHERE event_id = ? AND published_at IS NULL
                """, row.eventId());
    }

    private record Pending(UUID eventId, UUID aggregateId, String type, String json) {
    }
}