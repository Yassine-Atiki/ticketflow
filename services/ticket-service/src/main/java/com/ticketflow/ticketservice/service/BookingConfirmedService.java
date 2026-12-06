package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.event.dto.BookingConfirmedPayload;
import com.ticketflow.ticketservice.event.dto.BookingLine;
import com.ticketflow.ticketservice.repository.TicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class BookingConfirmedService {

    private final TicketRepository ticketRepository;
    private final BookingConfirmedValidator validator;

    public BookingConfirmedService(
            TicketRepository ticketRepository,
            BookingConfirmedValidator validator
    ) {
        this.ticketRepository = ticketRepository;
        this.validator = validator;
    }

    @Transactional
    public void handle(BookingConfirmedEvent event) {
        validator.validate(event);

        BookingConfirmedPayload payload = event.payload();
        Instant issuedAt = Instant.now();

        for (BookingLine line : payload.lines()) {
            for (int unitIndex = 1; unitIndex <= line.quantity(); unitIndex++) {
                ticketRepository.insertTicketIfAbsent(
                        UUID.randomUUID(),
                        payload.bookingId(),
                        line.bookingLineId(),
                        unitIndex,
                        payload.customerId().toString(),
                        payload.eventId(),
                        issuedAt
                );
            }
        }
    }
}