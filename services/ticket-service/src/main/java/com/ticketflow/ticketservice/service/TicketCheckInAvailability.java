package com.ticketflow.ticketservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TicketCheckInAvailability {
    public static final String CANCELLATION_LISTENER_ID = "ticket-booking-cancelled";

    private final KafkaListenerEndpointRegistry listeners;
    private final boolean enabled;

    public TicketCheckInAvailability(KafkaListenerEndpointRegistry listeners,
                                     @Value("${ticket.check-in.enabled:false}") boolean enabled) {
        this.listeners = listeners;
        this.enabled = enabled;
    }

    public void requireAvailable() {
        var cancellationListener = listeners.getListenerContainer(CANCELLATION_LISTENER_ID);
        if (!enabled || cancellationListener == null || !cancellationListener.isRunning()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Check-in indisponible");
        }
    }
}
