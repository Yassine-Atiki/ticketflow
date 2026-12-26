package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.api.TicketPage;
import com.ticketflow.ticketservice.api.MyTicketDetail;
import com.ticketflow.ticketservice.api.TicketSummary;
import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Optional;
import java.util.UUID;

@Service
public class TicketQueryService {
    private final TicketRepository repository;
    private final ControlCodeCipher cipher;

    public TicketQueryService(TicketRepository repository, ControlCodeCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public TicketPage listMine(String subject, int page, int size, TicketStatus status) {
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "issuedAt"));
        Page<Ticket> tickets = status == null
                ? repository.findByOwnerSubject(subject, pageable)
                : repository.findByOwnerSubjectAndStatus(subject, status, pageable);
        return new TicketPage(tickets.map(ticket -> new TicketSummary(
                ticket.getId(), ticket.getBookingId(), ticket.getEventId(),
                ticket.getStatus(), ticket.getIssuedAt())).getContent(),
                page, size, tickets.getTotalElements(), tickets.getTotalPages());
    }
    @Transactional
    public Optional<MyTicketDetail> findMine(UUID ticketId, String subject) {
        return repository.findByIdAndOwnerSubject(ticketId, subject).map(ticket -> {
            String encryptedCode = ticket.getEncryptedControlCode();
            if (encryptedCode == null) {
                // Les billets existants obtiennent leur code à la première consultation.
                String controlCode = cipher.newCode();
                encryptedCode = cipher.encrypt(controlCode);
                ticket.setEncryptedControlCode(encryptedCode);
                ticket.setControlCodeFingerprint(ControlCodeFingerprint.of(controlCode));
            }
            return new MyTicketDetail(ticket.getId(), ticket.getBookingId(), ticket.getBookingLineId(),
                    ticket.getUnitIndex(), ticket.getEventId(), ticket.getStatus(), ticket.getIssuedAt(),
                    cipher.decrypt(encryptedCode));
        });
    }
}
