package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.event.dto.BookingConfirmedPayload;
import com.ticketflow.ticketservice.event.dto.BookingLine;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.repository.TicketBookingState;
import com.ticketflow.ticketservice.event.TicketIssuedEvent;
import com.ticketflow.ticketservice.outbox.TicketOutbox;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class BookingConfirmedService {

    private final TicketRepository ticketRepository;
    private final BookingConfirmedValidator validator;
    private final TicketOutbox outbox;
    private final ControlCodeCipher cipher;
    private final TicketBookingState bookingState;

    public BookingConfirmedService(
            TicketRepository ticketRepository,
            BookingConfirmedValidator validator,
            TicketOutbox outbox,
            ControlCodeCipher cipher,
            TicketBookingState bookingState
    ) {
        this.ticketRepository = ticketRepository;
        this.validator = validator;
        this.outbox = outbox;
        this.cipher = cipher;
        this.bookingState = bookingState;
    }

    @Transactional
    public void handle(BookingConfirmedEvent event) {
        validator.validate(event);

        BookingConfirmedPayload payload = event.payload();
        if (bookingState.lockAndIsCancelled(payload.bookingId())) {
            return;
        }
        Instant issuedAt = Instant.now();

        for (BookingLine line : payload.lines()) {
            for (int unitIndex = 1; unitIndex <= line.quantity(); unitIndex++) {
                UUID ticketId = UUID.randomUUID();
                String controlCode = cipher.newCode();
                int inserted = ticketRepository.insertTicketIfAbsent(
                        ticketId,
                        payload.bookingId(),
                        line.bookingLineId(),
                        unitIndex,
                        payload.customerId().toString(),
                        payload.eventId(),
                        issuedAt,
                        cipher.encrypt(controlCode),
                        ControlCodeFingerprint.of(controlCode)
                );
                if (inserted == 1) {
                    outbox.add(new TicketIssuedEvent(UUID.randomUUID(), "TicketIssued", 1,
                            issuedAt, ticketId, event.correlationId(),
                            new TicketIssuedEvent.Payload(ticketId, payload.bookingId())));
                }
            }
        }
    }
}
