package com.ticketflow.paymentservice.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PaymentProcessedEvents {

    private final JdbcTemplate jdbc;

    public PaymentProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean alreadyProcessed(UUID eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_processed_event WHERE event_id = ?",
                Integer.class,
                eventId);
        return count != null && count > 0;
    }

    public void markProcessed(UUID eventId, String eventType) {
        try {
            jdbc.update("""
                    INSERT INTO payment_processed_event (event_id, event_type, processed_at)
                    VALUES (?, ?, ?)
                    """, eventId, eventType, Timestamp.from(Instant.now()));
        } catch (DataIntegrityViolationException ignored) {
            // Another delivery already recorded this event.
        }
    }
}
