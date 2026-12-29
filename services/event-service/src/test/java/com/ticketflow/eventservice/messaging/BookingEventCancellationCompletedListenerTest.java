package com.ticketflow.eventservice.messaging;

import com.ticketflow.eventservice.service.EventService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BookingEventCancellationCompletedListenerTest {

    private static final String TOPIC = "booking.event-cancellation.completed";

    private final EventService eventService = mock(EventService.class);
    private final BookingEventCancellationCompletedListener listener =
            new BookingEventCancellationCompletedListener(
                    JsonMapper.builder().build(), eventService
            );

    @Test
    void finalizesCancellationWhenBookingMessageMatchesKafkaKey() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlationId = UUID.randomUUID().toString();

        listener.onCompleted(new ConsumerRecord<>(
                TOPIC, 0, 0L, eventId.toString(),
                completedMessage(eventId, cancellationId, correlationId)
        ));

        verify(eventService).completeCancellation(eventId, cancellationId, correlationId);
    }

    @Test
    void rejectsBookingMessageWhenKafkaKeyDoesNotMatchAggregateId() {
        UUID eventId = UUID.randomUUID();
        var record = new ConsumerRecord<>(
                TOPIC, 0, 0L, UUID.randomUUID().toString(),
                completedMessage(eventId, UUID.randomUUID(), UUID.randomUUID().toString())
        );

        assertThatThrownBy(() -> listener.onCompleted(record))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(eventService);
    }

    private String completedMessage(UUID eventId, UUID cancellationId, String correlationId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "BookingEventCancellationCompleted",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-29T20:00:00Z",
                  "aggregateId": "%s",
                  "correlationId": "%s",
                  "payload": {
                    "eventId": "%s",
                    "cancellationId": "%s"
                  }
                }
                """.formatted(UUID.randomUUID(), eventId, correlationId, eventId, cancellationId);
    }
}