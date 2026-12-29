package com.ticketflow.ticketservice;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.event.BookingCancelledEvent;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.service.BookingCancelledService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BookingCancelledServiceTests {

    @Test
    void issuedTicketsAreCancelledAndReplayIsSafe() {
        TicketRepository tickets = mock(TicketRepository.class);
        UUID bookingId = UUID.randomUUID();
        Ticket issued = new Ticket(
                UUID.randomUUID(), bookingId, UUID.randomUUID(), 1, "customer-a",
                UUID.randomUUID(), TicketStatus.ISSUED, Instant.now());
        when(tickets.findByBookingId(bookingId)).thenReturn(List.of(issued));
        var service = new BookingCancelledService(tickets);
        var event = new BookingCancelledEvent(
                UUID.randomUUID(), "BookingCancelled", 1, Instant.now(), bookingId,
                new BookingCancelledEvent.Payload(bookingId, UUID.randomUUID(), UUID.randomUUID(), "CANCELLED"));

        service.handle(event);
        service.handle(event);

        org.junit.jupiter.api.Assertions.assertEquals(TicketStatus.CANCELLED, issued.getStatus());
        verify(tickets, org.mockito.Mockito.times(2)).findByBookingId(bookingId);
    }
}
