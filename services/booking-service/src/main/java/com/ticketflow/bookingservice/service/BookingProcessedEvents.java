package com.ticketflow.bookingservice.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class BookingProcessedEvents {

    private final JdbcTemplate jdbc;

    public BookingProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean alreadyProcessed(UUID eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_processed_event WHERE event_id = ?",
                Integer.class,
                eventId
        );
        return count != null && count > 0;
    }

    public void markProcessed(UUID eventId, String eventType) {
        jdbc.update("""
                INSERT INTO booking_processed_event (event_id, event_type, processed_at)
                VALUES (?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, eventType, Instant.now().atOffset(ZoneOffset.UTC));
    }
}
