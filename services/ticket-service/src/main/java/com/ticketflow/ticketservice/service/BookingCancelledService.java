package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.event.BookingCancelledEvent;
import com.ticketflow.ticketservice.repository.TicketBookingState;
import com.ticketflow.ticketservice.repository.TicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;

@Service
public class BookingCancelledService {
    private final TicketBookingState bookingState;
    private final TicketRepository tickets;

    public BookingCancelledService(TicketBookingState bookingState, TicketRepository tickets) {
        this.bookingState = bookingState;
        this.tickets = tickets;
    }

    @Transactional
    public void handle(BookingCancelledEvent event) {
        if (event == null || !"BookingCancelled".equals(event.eventType())
                || event.schemaVersion() != 1 || event.eventId() == null || event.occurredAt() == null
                || event.aggregateId() == null || event.payload() == null
                || !event.aggregateId().equals(event.payload().bookingId())
                || !"CANCELLED".equals(event.payload().status())) {
            throw new IllegalArgumentException("Message BookingCancelled invalide");
        }

        var bookingId = event.payload().bookingId();
        if (bookingState.lockAndIsCancelled(bookingId)) {
            return;
        }
        bookingState.recordCancellation(bookingId, event.eventId(), event.occurredAt().atOffset(ZoneOffset.UTC));
        tickets.cancelIssuedByBookingId(bookingId);
    }
}
