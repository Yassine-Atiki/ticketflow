package com.ticketflow.bookingservice.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Repository
public class EventBookingGuard {

    private final JdbcTemplate jdbc;

    public EventBookingGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID eventId) {

        jdbc.update("""
                INSERT INTO booking_event_guard (event_id)
                VALUES (?)
                ON CONFLICT (event_id) DO NOTHING
                """, eventId);

        jdbc.queryForObject("""
                SELECT event_id
                FROM booking_event_guard
                WHERE event_id = ?
                FOR UPDATE
                """, UUID.class, eventId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isCancellationRequested(UUID eventId) {

        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM booking_event_cancellation
                    WHERE event_id = ?
                )
                """, Boolean.class, eventId));
    }
}