package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.EventNotificationClient;
import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventNotificationLookupTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final Instant START = Instant.parse("2027-02-10T18:00:00Z");
    private static final Instant END = Instant.parse("2027-02-10T20:00:00Z");

    @Test
    void mapsTheValidatedSnapshotFields() {
        var snapshot = new EventNotificationSnapshotResponse(
                EVENT_ID, "PUBLISHED", START, END, 12L, "Salle A");
        var lookup = new EventNotificationLookup(clientReturning(snapshot));
        assertThat(lookup.findSnapshot(EVENT_ID)).contains(snapshot);
        assertThat(lookup.findSnapshot(EVENT_ID).orElseThrow().venueId()).isEqualTo(12L);
        assertThat(lookup.findSnapshot(EVENT_ID).orElseThrow().venueName()).isEqualTo("Salle A");
    }

    @Test
    void acceptsEachValidatedStatusWithUtcDates() {
        for (String status : List.of("DRAFT", "PUBLISHED", "CLOSED", "CANCELLATION_PENDING", "CANCELLED")) {
            var snapshot = new EventNotificationSnapshotResponse(
                    EVENT_ID, status, START, END, 12L, "Salle A");
            var lookup = new EventNotificationLookup(clientReturning(snapshot));
            assertThat(lookup.findSnapshot(EVENT_ID)).as(status).contains(snapshot);
            assertThat(lookup.findSnapshot(EVENT_ID).orElseThrow().startDate())
                    .isEqualTo(Instant.parse("2027-02-10T18:00:00Z"));
            assertThat(lookup.findSnapshot(EVENT_ID).orElseThrow().endDate())
                    .isEqualTo(Instant.parse("2027-02-10T20:00:00Z"));
        }
    }

    @Test
    void returnsAnEmptySnapshotWhenTheEventIsUnknown() {
        var lookup = new EventNotificationLookup(clientThrowing(notFound()));
        assertThat(lookup.findSnapshot(EVENT_ID)).isEmpty();
    }

    @Test
    void reportsAMismatchedEventIdAsARetryableFailure() {
        var mismatched = new EventNotificationSnapshotResponse(
                UUID.randomUUID(), "PUBLISHED", START, END, 12L, "Salle A");
        var lookup = new EventNotificationLookup(clientReturning(mismatched));
        assertThatThrownBy(() -> lookup.findSnapshot(EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void reportsIncompleteResponsesAsRetryableFailures() {
        var missingVenueName = new EventNotificationSnapshotResponse(
                EVENT_ID, "PUBLISHED", START, END, 12L, null);
        var missingDates = new EventNotificationSnapshotResponse(
                EVENT_ID, "PUBLISHED", START, null, 12L, "Salle A");
        var nullResponse = (EventNotificationSnapshotResponse) null;
        for (EventNotificationSnapshotResponse response : new EventNotificationSnapshotResponse[]{
                missingVenueName, missingDates}) {
            var lookup = new EventNotificationLookup(clientReturning(response));
            assertThatThrownBy(() -> lookup.findSnapshot(EVENT_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("incomplete");
        }
        var nullLookup = new EventNotificationLookup(clientReturning(nullResponse));
        assertThatThrownBy(() -> nullLookup.findSnapshot(EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsUnknownStatuses() {
        var unknownStatus = new EventNotificationSnapshotResponse(
                EVENT_ID, "SOMEWHERE", START, END, 12L, "Salle A");
        var lookup = new EventNotificationLookup(clientReturning(unknownStatus));
        assertThatThrownBy(() -> lookup.findSnapshot(EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected event status");
    }

    @Test
    void rejectsIncoherentDates() {
        var incoherent = new EventNotificationSnapshotResponse(
                EVENT_ID, "PUBLISHED", END, START, 12L, "Salle A");
        var lookup = new EventNotificationLookup(clientReturning(incoherent));
        assertThatThrownBy(() -> lookup.findSnapshot(EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent event dates");
    }

    @Test
    void wrapsHttpAndTimeoutFailuresWithoutLeakingTheResponse() {
        for (FeignException failure : new FeignException[]{
                serviceUnavailable(), unauthorized(), forbidden(), Mockito.mock(FeignException.class)}) {
            var lookup = new EventNotificationLookup(clientThrowing(failure));
            assertThatThrownBy(() -> lookup.findSnapshot(EVENT_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Event notification snapshot lookup failed");
        }
    }

    private static EventNotificationClient clientReturning(EventNotificationSnapshotResponse response) {
        return new EventNotificationClient() {
            @Override
            public EventNotificationSnapshotResponse findNotificationSnapshot(UUID eventId) {
                assertThat(eventId).isEqualTo(EVENT_ID);
                return response;
            }
        };
    }

    private static EventNotificationClient clientThrowing(FeignException failure) {
        return new EventNotificationClient() {
            @Override
            public EventNotificationSnapshotResponse findNotificationSnapshot(UUID eventId) {
                throw failure;
            }
        };
    }

    private static FeignException.NotFound notFound() {
        return new FeignException.NotFound("event not found", request(), null, Map.of());
    }

    private static FeignException.ServiceUnavailable serviceUnavailable() {
        return new FeignException.ServiceUnavailable("event-service down", request(), null, Map.of());
    }

    private static FeignException.Unauthorized unauthorized() {
        return new FeignException.Unauthorized("unauthorized", request(), null, Map.of());
    }

    private static FeignException.Forbidden forbidden() {
        return new FeignException.Forbidden("forbidden", request(), null, Map.of());
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET,
                "/api/v1/internal/events/" + EVENT_ID + "/notification-snapshot",
                Map.of(), null, StandardCharsets.UTF_8, null);
    }
}
