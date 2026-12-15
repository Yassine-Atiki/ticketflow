package com.ticketflow.ticketservice.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ticket.outbox.enabled", havingValue = "true")
public class TicketOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(TicketOutboxRelay.class);
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<Object, Object> kafka;
    private final String topic;

    public TicketOutboxRelay(JdbcTemplate jdbc, KafkaTemplate<Object, Object> kafka,
                             @Value("${ticket.outbox.topic}") String topic) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${ticket.outbox.delay-ms:5000}")
    @Transactional
    public void publish() {
        var events = jdbc.query("SELECT event_id, event_key, payload FROM ticket_outbox "
                        + "WHERE sent_at IS NULL ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1",
                (rs, row) -> new PendingEvent(rs.getObject("event_id", UUID.class),
                        rs.getString("event_key"), rs.getString("payload")));
        if (events.isEmpty()) return;
        PendingEvent event = events.getFirst();
        try {
            kafka.send(topic, event.key(), event.payload()).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Envoi interrompu", e);
        } catch (Exception e) {
            log.warn("Échec de publication de TicketIssued : une nouvelle tentative suivra");
            throw new IllegalStateException("Publication impossible", e);
        }
        jdbc.update("UPDATE ticket_outbox SET sent_at = CURRENT_TIMESTAMP WHERE event_id = ?", event.id());
    }

    private record PendingEvent(UUID id, String key, String payload) { }
}
