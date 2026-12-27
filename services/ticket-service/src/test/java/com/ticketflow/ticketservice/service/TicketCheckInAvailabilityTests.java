package com.ticketflow.ticketservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.web.server.ResponseStatusException;

import static com.ticketflow.ticketservice.service.TicketCheckInAvailability.CANCELLATION_LISTENER_ID;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TicketCheckInAvailabilityTests {
    private final KafkaListenerEndpointRegistry listeners = mock(KafkaListenerEndpointRegistry.class);

    @Test
    void requiresExplicitActivationEvenWithARunningConsumer() {
        var consumer = mock(MessageListenerContainer.class);
        when(listeners.getListenerContainer(CANCELLATION_LISTENER_ID)).thenReturn(consumer);
        when(consumer.isRunning()).thenReturn(true);
        assertUnavailable(new TicketCheckInAvailability(listeners, false));
    }

    @Test
    void activationRequiresACancellationConsumerThatHasStarted() {
        var availability = new TicketCheckInAvailability(listeners, true);
        assertUnavailable(availability);

        var consumer = mock(MessageListenerContainer.class);
        when(listeners.getListenerContainer(CANCELLATION_LISTENER_ID)).thenReturn(consumer);
        assertUnavailable(availability);

        when(consumer.isRunning()).thenReturn(true);
        assertDoesNotThrow(availability::requireAvailable);
    }

    private void assertUnavailable(TicketCheckInAvailability availability) {
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, availability::requireAvailable).getStatusCode());
    }
}
