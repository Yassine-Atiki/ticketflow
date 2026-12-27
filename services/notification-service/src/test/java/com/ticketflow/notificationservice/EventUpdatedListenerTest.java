package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class EventUpdatedListenerTest {

    private final UUID eventId = UUID.randomUUID();

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    private final EventUpdatedProcessor processor =
            mock(EventUpdatedProcessor.class);

    private final EventUpdatedListener listener =
            new EventUpdatedListener(objectMapper, processor);

    private String validJson() {
        var event = new EventUpdatedEvent(
                UUID.randomUUID(),
                eventId,
                "EventUpdated",
                Instant.parse("2027-02-01T10:00:00Z"),
                UUID.randomUUID().toString(),
                1,
                new EventUpdatedEvent.Payload(
                        7L, 3L,
                        new EventUpdatedEvent.Changes(
                                new EventUpdatedEvent.DateChange(
                                        Instant.parse("2027-06-10T10:00:00Z"),
                                        Instant.parse("2027-06-11T10:00:00Z")
                                ),
                                null,
                                null
                        )
                )
        );

        return objectMapper.writeValueAsString(event);
    }

    @Test
    void acceptsMatchingKafkaKey() {
        listener.onEventUpdated(
                eventId.toString(),
                validJson()
        );

        verify(processor).process(
                any(EventUpdatedEvent.class)
        );
    }

    @Test
    void rejectsMissingKafkaKey() {
        assertThatThrownBy(() ->
                listener.onEventUpdated(null, validJson())
        ).isInstanceOf(IllegalArgumentException.class)
         .hasMessageContaining("Kafka key");

        verifyNoInteractions(processor);
    }

    @Test
    void rejectsMismatchedKafkaKey() {
        assertThatThrownBy(() ->
                listener.onEventUpdated(
                        UUID.randomUUID().toString(),
                        validJson()
                )
        ).isInstanceOf(IllegalArgumentException.class)
         .hasMessageContaining("Kafka key");

        verifyNoInteractions(processor);
    }

    @Test
    void rejectsInvalidMessage() {
        assertThatThrownBy(() ->
                listener.onEventUpdated(
                        eventId.toString(),
                        "{\"eventType\":\"INVALID\"}"
                )
        ).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(processor);
    }
}