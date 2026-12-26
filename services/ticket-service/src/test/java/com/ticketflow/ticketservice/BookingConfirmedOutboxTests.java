package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.event.dto.BookingConfirmedPayload;
import com.ticketflow.ticketservice.event.dto.BookingLine;
import com.ticketflow.ticketservice.outbox.TicketOutbox;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.service.BookingConfirmedService;
import com.ticketflow.ticketservice.service.BookingConfirmedValidator;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BookingConfirmedOutboxTests {
    @Test
    void replayDoesNotAddAnotherOutboxEvent() {
        TicketRepository tickets = mock(TicketRepository.class);
        TicketOutbox outbox = mock(TicketOutbox.class);
        var cipher = new ControlCodeCipher(new byte[32]);
        var service = new BookingConfirmedService(tickets, new BookingConfirmedValidator(), outbox, cipher);
        var payload = new BookingConfirmedPayload(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                BigDecimal.TEN, "MAD", List.of(new BookingLine(UUID.randomUUID(), UUID.randomUUID(), 1)));
        var event = new BookingConfirmedEvent(UUID.randomUUID(), "BookingConfirmed", 1, Instant.now(),
                payload.bookingId(), "payment-order-137", payload);
        when(tickets.insertTicketIfAbsent(any(), any(), any(), anyInt(), anyString(), any(), any(),
                argThat(value -> cipher.decrypt(value).startsWith("tkt_")), anyString()))
                .thenReturn(1, 0);
        service.handle(event);
        service.handle(event);
        verify(outbox, times(1)).add(argThat(e -> e.payload().bookingId().equals(payload.bookingId())
                && e.eventType().equals("TicketIssued")
                && e.correlationId().equals(event.correlationId())));
    }
}
