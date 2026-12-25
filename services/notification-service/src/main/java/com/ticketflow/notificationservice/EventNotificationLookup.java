package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.EventNotificationClient;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import feign.FeignException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Authorized adapter over the Event internal snapshot contract. A genuine contract 404 means
 * the event is unknown and yields Optional.empty. Every other HTTP failure (401, 403, 5xx),
 * timeout or connectivity issue stays a bounded retryable error: an unavailable Event Service
 * never means the event is absent. Incomplete responses, an eventId that does not echo the
 * request, an unknown status or incoherent dates are likewise rejected as retryable errors.
 * Messages deliberately never embed Event response bodies or tokens. No reminder or change
 * decision is derived here.
 */
@Component
@ConditionalOnProperty(name = "notification.event.enabled", havingValue = "true")
public class EventNotificationLookup {

    private final EventNotificationClient eventClient;

    public EventNotificationLookup(EventNotificationClient eventClient) {
        this.eventClient = eventClient;
    }

    public Optional<EventNotificationSnapshotResponse> findSnapshot(UUID eventId) {
        EventNotificationSnapshotResponse snapshot;
        try {
            snapshot = eventClient.findNotificationSnapshot(eventId);
        } catch (FeignException failure) {
            if (failure.status() == 404) {
                return Optional.empty();
            }
            throw new IllegalStateException("Event notification snapshot lookup failed");
        }
        if (snapshot == null || !snapshot.complete()) {
            throw new IllegalStateException("Event notification snapshot response is incomplete");
        }
        if (!eventId.equals(snapshot.eventId())) {
            throw new IllegalStateException("Event notification snapshot does not match the requested event");
        }
        if (!snapshot.knownStatus()) {
            throw new IllegalStateException("Event notification snapshot contains an unexpected event status");
        }
        if (!snapshot.datesConsistent()) {
            throw new IllegalStateException("Event notification snapshot contains inconsistent event dates");
        }
        return Optional.of(snapshot);
    }
}
