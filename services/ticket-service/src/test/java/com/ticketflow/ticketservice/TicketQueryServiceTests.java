package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.service.TicketQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TicketQueryServiceTests {
    private final TicketRepository repository = mock(TicketRepository.class);
    private final TicketQueryService service = new TicketQueryService(repository, new ControlCodeCipher(new byte[32]));

    @Test
    void legacyTicketKeepsTheSameCodeAcrossReads() {
        Ticket ticket = new Ticket(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "customer-a", UUID.randomUUID(), TicketStatus.ISSUED, Instant.now());
        when(repository.findByIdAndOwnerSubject(ticket.getId(), "customer-a")).thenReturn(Optional.of(ticket));

        String firstCode = service.findMine(ticket.getId(), "customer-a").orElseThrow().controlCode();
        String secondCode = service.findMine(ticket.getId(), "customer-a").orElseThrow().controlCode();

        assertEquals(firstCode, secondCode);
        assertNotEquals(firstCode, ticket.getEncryptedControlCode());
    }

    @Test
    void listsOnlyTheJwtSubjectWithTheRequestedStatus() {
        Ticket ticket = new Ticket(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "customer-a", UUID.randomUUID(), TicketStatus.ISSUED, Instant.now());
        when(repository.findByOwnerSubjectAndStatus(eq("customer-a"), eq(TicketStatus.ISSUED),
                any(Pageable.class))).thenReturn(new PageImpl<>(List.of(ticket)));

        var result = service.listMine("customer-a", 0, 20, TicketStatus.ISSUED);

        assertEquals(1, result.items().size());
        assertEquals(ticket.getId(), result.items().getFirst().ticketId());
        verify(repository).findByOwnerSubjectAndStatus(eq("customer-a"), eq(TicketStatus.ISSUED),
                any(Pageable.class));
    }
}
