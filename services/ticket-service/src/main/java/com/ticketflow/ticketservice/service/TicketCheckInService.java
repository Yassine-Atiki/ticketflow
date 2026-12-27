package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.api.TicketCheckIn;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class TicketCheckInService {
    private final TicketRepository repository;
    private final JdbcTemplate jdbc;

    public TicketCheckInService(TicketRepository repository, JdbcTemplate jdbc) {
        this.repository = repository;
        this.jdbc = jdbc;
    }

    @Transactional
    public TicketCheckIn checkIn(String controlCode, String adminSubject, UUID correlationId) {
        var ticket = repository.findForCheckIn(ControlCodeFingerprint.of(controlCode))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Billet inconnu"));
        if (ticket.getStatus() != TicketStatus.ISSUED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Billet " + ticket.getStatus().name());
        }
        Instant usedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ticket.markUsed(usedAt);
        jdbc.update("""
                INSERT INTO public.ticket_check_in_audit
                    (ticket_id, admin_subject, action, occurred_at, correlation_id)
                VALUES (?, ?, 'CHECK_IN', ?, ?)
                """, ticket.getId(), adminSubject, OffsetDateTime.ofInstant(usedAt, ZoneOffset.UTC), correlationId);
        return new TicketCheckIn(ticket.getId(), ticket.getStatus(), ticket.getUsedAt());
    }
}
