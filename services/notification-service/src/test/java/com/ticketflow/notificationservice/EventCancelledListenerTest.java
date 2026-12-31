package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class EventCancelledListenerTest {

    private static final UUID EVENT_ID        = UUID.randomUUID();
    private static final UUID CANCELLATION_ID = UUID.randomUUID();
    private static final UUID MESSAGE_ID      = UUID.randomUUID();

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EventCancelledProcessor processor = mock(EventCancelledProcessor.class);
    private final EventCancelledListener listener = new EventCancelledListener(objectMapper, processor);

    // -------------------------------------------------------------------------
    // Valid message
    // -------------------------------------------------------------------------

    @Test
    void delegatesValidMessageToProcessor() {
        listener.onEventCancelled(EVENT_ID.toString(), validJson());
        verify(processor).process(any(EventCancelledEvent.class));
    }

    // -------------------------------------------------------------------------
    // Invalid / malformed messages — must NOT reach the processor
    // -------------------------------------------------------------------------

    @Test
    void rejectsNullBody() {
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), null))
                .isInstanceOf(Exception.class);
        verifyNoInteractions(processor);
    }

    @Test
    void rejectsBlankBody() {
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), "   "))
                .isInstanceOf(Exception.class);
        verifyNoInteractions(processor);
    }

    @Test
    void rejectsInvalidJson() {
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), "{not-json}"))
                .isInstanceOf(Exception.class);
        verifyNoInteractions(processor);
    }

    @Test
    void rejectsWrongEventType() {
        String json = validJsonWith("eventType", "EventUpdated");
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), json))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(processor);
    }

    @Test
    void rejectsWrongSchemaVersion() {
        String json = validJsonWith("schemaVersion", "2");
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), json))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(processor);
    }

    @Test
    void rejectsMissingCancellationId() {
        // Replace cancellationId with null in the payload
        String json = "{\"eventId\":\"" + MESSAGE_ID + "\","
                + "\"aggregateId\":\"" + EVENT_ID + "\","
                + "\"eventType\":\"EventCancelled\","
                + "\"occurredAt\":\"2027-05-01T12:00:00Z\","
                + "\"correlationId\":\"corr\","
                + "\"schemaVersion\":1,"
                + "\"payload\":{\"status\":\"CANCELLED\",\"cancellationId\":null}}";
        assertThatThrownBy(() -> listener.onEventCancelled(EVENT_ID.toString(), json))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(processor);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    @Test
    void rejectsMissingKafkaKey() {
        assertThatThrownBy(() ->
                listener.onEventCancelled(null, validJson())
        ).isInstanceOf(IllegalArgumentException.class)
         .hasMessageContaining("Kafka key");

        verifyNoInteractions(processor);
    }

    @Test
    void rejectsMismatchedKafkaKey() {
        assertThatThrownBy(() ->
                listener.onEventCancelled(
                        UUID.randomUUID().toString(),
                        validJson()
                )
        ).isInstanceOf(IllegalArgumentException.class)
         .hasMessageContaining("Kafka key");

        verifyNoInteractions(processor);
    }

    private String validJson() {
        return "{\"eventId\":\"" + MESSAGE_ID + "\","
                + "\"aggregateId\":\"" + EVENT_ID + "\","
                + "\"eventType\":\"EventCancelled\","
                + "\"occurredAt\":\"2027-05-01T12:00:00Z\","
                + "\"correlationId\":\"corr-" + CANCELLATION_ID + "\","
                + "\"schemaVersion\":1,"
                + "\"payload\":{\"status\":\"CANCELLED\","
                + "\"cancellationId\":\"" + CANCELLATION_ID + "\"}}";
    }

    private String validJsonWith(String field, String value) {
        // Simple token replacement in the valid JSON string
        return validJson().replace(
                "\"" + field + "\":\"" + switch (field) {
                    case "eventType" -> "EventCancelled";
                    case "schemaVersion" -> "1"; // numeric, handled below
                    default -> value;
                } + "\"",
                "\"" + field + "\":\"" + value + "\""
        ).replace(
                "\"schemaVersion\":1",
                "schemaVersion".equals(field) ? "\"schemaVersion\":" + value : "\"schemaVersion\":1"
        );
    }
}
