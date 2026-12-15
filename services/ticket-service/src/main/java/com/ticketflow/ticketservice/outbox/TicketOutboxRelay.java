package com.ticketflow.ticketservice.outbox;

import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ticket.outbox.enabled", havingValue = "true")
public class TicketOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(TicketOutboxRelay.class);
    private static final int BATCH_SIZE = 20;
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<Object, Object> kafka;
    private final String topic;
    private final TransactionTemplate transaction;

    public TicketOutboxRelay(JdbcTemplate jdbc, KafkaTemplate<Object, Object> kafka,
                             PlatformTransactionManager transactionManager,
                             @Value("${ticket.outbox.topic:}") String topic) {
        if (topic.isBlank()) {
            throw new IllegalArgumentException("Configure ticket.outbox.topic before enabling the relay");
        }
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${ticket.outbox.delay-ms:5000}")
    public void publish() {
        for (int i = 0; i < BATCH_SIZE; i++) {
            if (!Boolean.TRUE.equals(transaction.execute(status -> publishNext()))) {
                return;
            }
        }
    }

    private boolean publishNext() {
        var events = jdbc.query("""
                        SELECT event_id, event_key, payload, attempts FROM public.ticket_outbox
                        WHERE sent_at IS NULL AND failed_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
                        ORDER BY next_attempt_at, created_at, event_id
                        LIMIT 1 FOR UPDATE SKIP LOCKED
                        """,
                (rs, row) -> new PendingEvent(rs.getObject("event_id", UUID.class),
                        rs.getString("event_key"), rs.getString("payload"), rs.getInt("attempts")));
        if (events.isEmpty()) {
            return false;
        }
        PendingEvent event = events.getFirst();
        try {
            kafka.send(topic, event.key(), event.payload()).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Envoi interrompu", e);
        } catch (Exception e) {
            recordFailure(event, e);
            return true;
        }
        jdbc.update("UPDATE public.ticket_outbox SET sent_at = CURRENT_TIMESTAMP WHERE event_id = ?", event.id());
        return true;
    }

    private void recordFailure(PendingEvent event, Exception error) {
        if (isPermanentRecordFailure(error)) {
            jdbc.update("""
                    UPDATE public.ticket_outbox SET attempts = attempts + 1, failed_at = CURRENT_TIMESTAMP
                    WHERE event_id = ?
                    """, event.id());
            log.error("TicketIssued mis en quarantaine : eventId={}", event.id());
            return;
        }
        int delaySeconds = Math.min(300, 5 << Math.min(event.attempts(), 6));
        jdbc.update("""
                UPDATE public.ticket_outbox SET attempts = attempts + 1,
                    next_attempt_at = clock_timestamp() + make_interval(secs => ?)
                WHERE event_id = ?
                """, delaySeconds, event.id());
        log.warn("TicketIssued en attente de reprise : eventId={}, prochain essai dans {} s",
                event.id(), delaySeconds);
    }

    private boolean isPermanentRecordFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof RecordTooLargeException || cause instanceof SerializationException) {
                return true;
            }
        }
        return false;
    }

    private record PendingEvent(UUID id, String key, String payload, int attempts) { }
}
