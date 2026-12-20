package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.api.TicketCheckIn;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@Service
public class TicketCheckInService {
    private final TicketRepository repository;

    public TicketCheckInService(TicketRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public TicketCheckIn checkIn(String controlCode) {
        var ticket = repository.findForCheckIn(ControlCodeFingerprint.of(controlCode))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Billet inconnu"));
        if (ticket.getStatus() != TicketStatus.ISSUED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Billet " + ticket.getStatus().name());
        }
        ticket.markUsed(Instant.now());
        return new TicketCheckIn(ticket.getId(), ticket.getStatus(), ticket.getUsedAt());
    }
}
