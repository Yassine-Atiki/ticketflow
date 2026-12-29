package com.ticketflow.ticketservice.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class TicketBookingState {
    private final JdbcTemplate jdbc;

    public TicketBookingState(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // Les deux consommateurs prennent ce verrou avant de toucher aux billets.
    public boolean lockAndIsCancelled(UUID bookingId) {
        jdbc.update("""
                INSERT INTO public.ticket_booking_state (booking_id) VALUES (?)
                ON CONFLICT (booking_id) DO NOTHING
                """, bookingId);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT cancelled_at IS NOT NULL
                FROM public.ticket_booking_state WHERE booking_id = ? FOR UPDATE
                """, Boolean.class, bookingId));
    }

    public void recordCancellation(UUID bookingId, UUID eventId, OffsetDateTime cancelledAt) {
        jdbc.update("""
                UPDATE public.ticket_booking_state
                SET cancellation_event_id = ?, cancelled_at = ? WHERE booking_id = ?
                """, eventId, cancelledAt, bookingId);
    }
}
