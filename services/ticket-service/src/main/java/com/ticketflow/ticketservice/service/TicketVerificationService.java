package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.api.TicketVerification;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TicketVerificationService {
    private final TicketRepository repository;

    public TicketVerificationService(TicketRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public TicketVerification verify(String controlCode) {
        return repository.findByControlCodeFingerprint(ControlCodeFingerprint.of(controlCode))
                .map(ticket -> new TicketVerification(true, ticket.getStatus().name(), ticket.getId()))
                .orElseGet(() -> new TicketVerification(false, "UNKNOWN", null));
    }
}
