package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.event.BookingCancelledEvent;
import com.ticketflow.ticketservice.repository.TicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class BookingCancelledService {

    private final TicketRepository tickets;

    public BookingCancelledService(TicketRepository tickets) {
        this.tickets = tickets;
    }

    @Transactional
    public void handle(BookingCancelledEvent event) {
        if (event == null
                || event.eventId() == null
                || !"BookingCancelled".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.payload() == null
                || event.payload().bookingId() == null) {
            throw new IllegalArgumentException("BookingCancelled invalide");
        }
        UUID bookingId = event.payload().bookingId();
        for (Ticket ticket : tickets.findByBookingId(bookingId)) {
            if (ticket.getStatus() == TicketStatus.ISSUED) {
                ticket.cancel();
            }
        }
    }
}
