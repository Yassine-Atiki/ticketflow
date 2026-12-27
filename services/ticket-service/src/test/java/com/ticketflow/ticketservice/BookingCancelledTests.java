package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.kafka.BookingCancelledConsumer;
import com.ticketflow.ticketservice.repository.TicketBookingState;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.service.BookingCancelledService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class BookingCancelledTests {
    private final TicketBookingState state = mock(TicketBookingState.class);
    private final TicketRepository tickets = mock(TicketRepository.class);
    private final BookingCancelledConsumer consumer = new BookingCancelledConsumer(JsonMapper.builder().build(),
            new BookingCancelledService(state, tickets));
    private final UUID bookingId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @Test
    void acceptsIndividualAndCollectiveCancellationAndRecordsOnlyOnce() {
        when(state.lockAndIsCancelled(bookingId)).thenReturn(false, true);
        consumer.receive(message(bookingId, "CANCELLED", ""));
        consumer.receive(message(bookingId, "CANCELLED", """
                , "cancellationId": "9d777e7f-7db1-40c0-9c61-d118ffaa65ab", "reason": "EVENT_CANCELLED"
                """));
        verify(state).recordCancellation(bookingId, eventId, OffsetDateTime.parse("2026-12-01T10:00:00Z"));
        verify(tickets).cancelIssuedByBookingId(bookingId);
        verifyNoMoreInteractions(tickets);
    }

    @Test
    void refusesMismatchedAggregateAndNonCancelledStatus() {
        assertThrows(IllegalArgumentException.class, () -> consumer.receive(message(UUID.randomUUID(), "CANCELLED", "")));
        assertThrows(IllegalArgumentException.class, () -> consumer.receive(message(bookingId, "CONFIRMED", "")));
        verifyNoInteractions(state, tickets);
    }

    private String message(UUID aggregateId, String status, String extraPayload) {
        return """
                {"eventId":"%s","eventType":"BookingCancelled","schemaVersion":1,
                 "occurredAt":"2026-12-01T10:00:00Z","aggregateId":"%s",
                 "payload":{"bookingId":"%s","status":"%s","customerId":"%s","eventId":"%s"%s}}
                """.formatted(eventId, aggregateId, bookingId, status, UUID.randomUUID(), UUID.randomUUID(), extraPayload);
    }
}
