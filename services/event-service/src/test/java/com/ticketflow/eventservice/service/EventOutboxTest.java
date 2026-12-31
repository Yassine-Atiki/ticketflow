package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.messaging.EventOutboxPublisher;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import jakarta.persistence.EntityManager;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.ticketflow.eventservice.dto.UpdateEventScheduleRequest;
import com.ticketflow.eventservice.dto.CapacityRequest;

@SpringBootTest(properties = "spring.config.location=classpath:/application-test.properties")
@ActiveProfiles("test")
@Transactional
class EventOutboxTest {

    @Autowired
    EventService service;

    @Autowired
    EntityManager em;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    CapacityService capacityService;

    private JsonNode decoded(String json) {
        var node = mapper.readTree(json);
        // H2 casts a string parameter to a JSON string; PostgreSQL parses it as an object.
        return node.isTextual() ? mapper.readTree(node.asText()) : node;
    }

    private UUID draft() {
        var category = new Category("Music", "Concerts");
        var venue = new Venue("Hall", "Address", "City", 200);
        em.persist(category);
        em.persist(venue);

        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var request = new CreateEventRequest(
                "Concert",
                "Description",
                category.getId(),
                venue.getId(),
                start,
                start.plus(2, ChronoUnit.HOURS),
                null,
                List.of(new CreateEventRequest.TicketTierRequest(
                        "Standard", new BigDecimal("100"), "MAD", 50
                ))
        );

        UUID id = service.createDraft(request, "org");
        em.flush();
        return id;
    }
    @Test
    void rejectsVenueWithCapacityBelowTicketQuota() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        var before = service.getNotificationSnapshot(id);

        var smallerVenue = new Venue("Small Hall", "Address", "City", 49);
        em.persist(smallerVenue);
        em.flush();

        var request = new UpdateEventScheduleRequest(
                before.startDate(), before.endDate(), smallerVenue.getId()
        );

        assertThatThrownBy(() ->
                service.updateSchedule(id, request, "org", false, "corr-u"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(409);
                    assertThat(error.getReason()).isEqualTo(
                            "La capacité du nouveau lieu est inférieure au nombre total de places proposées."
                    );
                });

        em.flush();
        var after = service.getNotificationSnapshot(id);
        assertThat(after.venueId()).isEqualTo(before.venueId());
        assertThat(after.scheduleVersion()).isEqualTo(before.scheduleVersion());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, id, "EventUpdated"
        )).isZero();
    }

    @Test
    void acceptsVenueWithCapacityEqualToTicketQuota() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        var before = service.getNotificationSnapshot(id);

        var matchingVenue = new Venue("Matching Hall", "Address", "City", 50);
        em.persist(matchingVenue);
        em.flush();

        var request = new UpdateEventScheduleRequest(
                before.startDate(), before.endDate(), matchingVenue.getId()
        );

        service.updateSchedule(id, request, "org", false, "corr-u");
        em.flush();

        var after = service.getNotificationSnapshot(id);
        assertThat(after.venueId()).isEqualTo(matchingVenue.getId());
        assertThat(after.scheduleVersion()).isEqualTo(before.scheduleVersion() + 1);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, id, "EventUpdated"
        )).isEqualTo(1);
    }


    @Test
    void closedEventCanChangeVenueBeforeStart() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        service.close(id, "org", false, "corr-c");
        var before = service.getNotificationSnapshot(id);

        var matchingVenue = new Venue("Matching Hall", "Address", "City", 50);
        em.persist(matchingVenue);
        em.flush();

        var request = new UpdateEventScheduleRequest(
                before.startDate(), before.endDate(), matchingVenue.getId()
        );

        service.updateSchedule(id, request, "org", false, "corr-u");
        em.flush();

        var after = service.getNotificationSnapshot(id);
        assertThat(after.venueId()).isEqualTo(matchingVenue.getId());
        assertThat(after.scheduleVersion()).isEqualTo(before.scheduleVersion() + 1);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, id, "EventUpdated"
        )).isEqualTo(1);
    }


    @Test
    void publishWritesOutboxAndCorrelation() {
        UUID id = draft();
        String correlationId = "550E8400-E29B-41D4-A716-446655440000";
        service.publish(id, "org", false, correlationId);
        em.flush();

        var row = jdbc.queryForMap(
                "SELECT event_type, payload, published_at FROM event_outbox WHERE aggregate_id = ?",
                id
        );
        assertThat(row.get("EVENT_TYPE")).isEqualTo("EventPublished");
        assertThat(row.get("PUBLISHED_AT")).isNull();

        String json = jdbc.queryForObject(
                "SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ?",
                String.class, id
        );
        var message = decoded(json);
        assertThat(message.get("eventType").asText()).isEqualTo("EventPublished");
        assertThat(message.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(message.get("aggregateId").asText()).isEqualTo(id.toString());
        assertThat(message.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(message.get("payload").get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(message.get("eventId").asText()).isNotBlank();
        assertThat(message.get("occurredAt").asText()).isNotBlank();
    }

    @Test
    void closeWritesSecondMessage() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        service.close(id, "org", false, "corr-c");
        em.flush();

        assertThat(jdbc.queryForList(
                "SELECT event_type FROM event_outbox WHERE aggregate_id = ? ORDER BY sequence_id",
                String.class, id
        )).containsExactly("EventPublished", "EventClosed");

        String json = jdbc.queryForObject(
                "SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                String.class, id, "EventClosed"
        );
        var message = decoded(json);
        String correlationId = message.get("correlationId").asText();

        assertThat(message.get("eventType").asText()).isEqualTo("EventClosed");
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        assertThat(message.get("payload").get("status").asText()).isEqualTo("CLOSED");
    }
    @Test
    void cancellationRequestIsPersistedAndRetryDoesNotCreateAnotherMessage() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");

        Object previousFlag = ReflectionTestUtils.getField(service, "cancellationSagaEnabled");
        ReflectionTestUtils.setField(service, "cancellationSagaEnabled", true);
        try {
            var first = service.cancel(id, "org", false);
            var retry = service.cancel(id, "org", false);
            em.flush();

            assertThat(first.status()).isEqualTo("CANCELLATION_PENDING");
            assertThat(retry.status()).isEqualTo("CANCELLATION_PENDING");

            var saga = jdbc.queryForMap("""
                    SELECT cancellation_id, correlation_id, completed_at
                    FROM event_cancellation_saga
                    WHERE event_id = ?
                    """, id);
            assertThat(saga.get("completed_at")).isNull();

            String json = jdbc.queryForObject("""
                    SELECT CAST(payload AS varchar)
                    FROM event_outbox
                    WHERE aggregate_id = ? AND event_type = 'EventCancellationRequested'
                    """, String.class, id);

            var message = decoded(json);
            var payload = message.get("payload");

            assertThat(message.get("eventType").asText())
                    .isEqualTo("EventCancellationRequested");
            assertThat(message.get("aggregateId").asText()).isEqualTo(id.toString());
            assertThat(message.get("correlationId").asText())
                    .isEqualTo(saga.get("correlation_id"));
            assertThat(payload.get("eventId").asText()).isEqualTo(id.toString());
            assertThat(payload.get("cancellationId").asText())
                    .isEqualTo(saga.get("cancellation_id").toString());
        } finally {
            ReflectionTestUtils.setField(service, "cancellationSagaEnabled", previousFlag);
        }
    }

    @Test
    void cancelsClosedEventBeforeStartWithoutEnablingSagaByDefault() {
        UUID id = draft();
        service.publish(id, "org", false);
        service.close(id, "org", false);

        assertThat(service.cancel(id, "org", false).status()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_cancellation_saga WHERE event_id = ?",
                Integer.class, id
        )).isZero();
    }

    @Test
    void cancellationCompletionChecksIdentityAndPublishesOnlyOneFinalMessage() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");

        Object previousFlag = ReflectionTestUtils.getField(service, "cancellationSagaEnabled");
        ReflectionTestUtils.setField(service, "cancellationSagaEnabled", true);
        try {
            service.cancel(id, "org", false);
            em.flush();

            var saga = jdbc.queryForMap("""
                    SELECT cancellation_id, correlation_id
                    FROM event_cancellation_saga
                    WHERE event_id = ?
                    """, id);

            UUID cancellationId = UUID.fromString(saga.get("cancellation_id").toString());
            String correlationId = (String) saga.get("correlation_id");

            assertThatThrownBy(() ->
                    service.completeCancellation(id, UUID.randomUUID(), correlationId))
                    .isInstanceOf(IllegalArgumentException.class);

            assertThat(service.getNotificationSnapshot(id).status())
                    .isEqualTo("CANCELLATION_PENDING");

            service.completeCancellation(id, cancellationId, correlationId);
            service.completeCancellation(id, cancellationId, correlationId);
            em.flush();

            assertThat(service.getNotificationSnapshot(id).status()).isEqualTo("CANCELLED");

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM event_cancellation_saga
                    WHERE event_id = ? AND completed_at IS NOT NULL
                    """, Integer.class, id)).isEqualTo(1);

            String json = jdbc.queryForObject("""
                    SELECT CAST(payload AS varchar)
                    FROM event_outbox
                    WHERE aggregate_id = ? AND event_type = 'EventCancelled'
                    """, String.class, id);

            var message = decoded(json);
            assertThat(message.get("correlationId").asText()).isEqualTo(correlationId);
            assertThat(message.get("payload").get("status").asText()).isEqualTo("CANCELLED");
            assertThat(message.get("payload").get("cancellationId").asText())
                    .isEqualTo(cancellationId.toString());
        } finally {
            ReflectionTestUtils.setField(service, "cancellationSagaEnabled", previousFlag);
        }
    }
    @Test
    void cancellationBlocksNewHoldsAndCompletesAfterExistingHoldIsReleased() {
        UUID id = draft();
        var published = service.publish(id, "org", false, "corr-p");
        UUID tierId = published.tiers().getFirst().id();
        UUID bookingId = UUID.randomUUID();
        var lines = List.of(new CapacityRequest.CapacityLine(tierId, 1));

        assertThat(capacityService.reserve(id, new CapacityRequest(bookingId, lines)).created())
                .isTrue();

        Object previousFlag = ReflectionTestUtils.getField(service, "cancellationSagaEnabled");
        ReflectionTestUtils.setField(service, "cancellationSagaEnabled", true);
        try {
            service.cancel(id, "org", false);
            em.flush();

            var saga = jdbc.queryForMap("""
                    SELECT cancellation_id, correlation_id
                    FROM event_cancellation_saga
                    WHERE event_id = ?
                    """, id);
            UUID cancellationId = UUID.fromString(saga.get("cancellation_id").toString());
            String correlationId = (String) saga.get("correlation_id");

            assertThatThrownBy(() ->
                    capacityService.reserve(id, new CapacityRequest(UUID.randomUUID(), lines)))
                    .isInstanceOf(ResponseStatusException.class);

            assertThatThrownBy(() ->
                    service.completeCancellation(id, cancellationId, correlationId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("retenues");

            assertThat(service.getNotificationSnapshot(id).status())
                    .isEqualTo("CANCELLATION_PENDING");

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM event_outbox
                    WHERE aggregate_id = ? AND event_type = 'EventCancelled'
                    """, Integer.class, id)).isZero();

            capacityService.release(id, bookingId);
            service.completeCancellation(id, cancellationId, correlationId);
            em.flush();

            assertThat(service.getNotificationSnapshot(id).status()).isEqualTo("CANCELLED");

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM event_outbox
                    WHERE aggregate_id = ? AND event_type = 'EventCancelled'
                    """, Integer.class, id)).isEqualTo(1);
        } finally {
            ReflectionTestUtils.setField(service, "cancellationSagaEnabled", previousFlag);
        }
    }

    @Test
    void closedEventCancellationSagaWaitsForExistingHoldRelease() {
        UUID id = draft();
        var published = service.publish(id, "org", false, "corr-p");
        UUID tierId = published.tiers().getFirst().id();
        UUID bookingId = UUID.randomUUID();
        capacityService.reserve(id, new CapacityRequest(
                bookingId, List.of(new CapacityRequest.CapacityLine(tierId, 1))
        ));
        service.close(id, "org", false, "corr-c");

        Object previousFlag = ReflectionTestUtils.getField(service, "cancellationSagaEnabled");
        ReflectionTestUtils.setField(service, "cancellationSagaEnabled", true);
        try {
            assertThat(service.cancel(id, "org", false).status())
                    .isEqualTo("CANCELLATION_PENDING");
            var saga = jdbc.queryForMap("""
                    SELECT cancellation_id, correlation_id
                    FROM event_cancellation_saga
                    WHERE event_id = ?
                    """, id);
            UUID cancellationId = UUID.fromString(saga.get("cancellation_id").toString());
            String correlationId = (String) saga.get("correlation_id");

            assertThatThrownBy(() ->
                    service.completeCancellation(id, cancellationId, correlationId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("retenues");

            capacityService.release(id, bookingId);
            service.completeCancellation(id, cancellationId, correlationId);
            assertThat(service.getNotificationSnapshot(id).status()).isEqualTo("CANCELLED");
        } finally {
            ReflectionTestUtils.setField(service, "cancellationSagaEnabled", previousFlag);
        }
    }

        @Test
        void rejectsPastStartDateWithoutChangingScheduleOrWritingUpdate() {
            UUID id = draft();
            service.publish(id, "org", false, "corr-p");
            var before = service.getNotificationSnapshot(id);

            Instant pastStart = Instant.now().minusSeconds(7200);
            var request = new UpdateEventScheduleRequest(
                    pastStart,
                    pastStart.plusSeconds(3600),
                    before.venueId()
            );

            assertThatThrownBy(() ->
                    service.updateSchedule(id, request, "org", false, "corr-u"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                        assertThat(error.getStatusCode().value()).isEqualTo(409);
                        assertThat(error.getReason())
                                .isEqualTo("La nouvelle date de début doit être dans le futur.");
                    });

            em.flush();
            var after = service.getNotificationSnapshot(id);
            assertThat(after.startDate()).isEqualTo(before.startDate());
            assertThat(after.scheduleVersion()).isEqualTo(before.scheduleVersion());

            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox "
                            + "WHERE aggregate_id = ? AND event_type = 'EventUpdated'",
                    Integer.class, id
            )).isZero();
        }
    @Test
    void keepsScheduleVersionAfterClosingAndPublishesOnlyOneUpdate() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");

        var before = service.getNotificationSnapshot(id);
        var request = new UpdateEventScheduleRequest(
                before.startDate().plusSeconds(3600),
                before.endDate().plusSeconds(3600),
                before.venueId()
        );

        service.updateSchedule(id, request, "org", false, "corr-u");
        var afterUpdate = service.getNotificationSnapshot(id);

        service.updateSchedule(id, request, "org", false, "corr-repeat");
        service.close(id, "org", false, "corr-c");
        em.flush();

        var afterClose = service.getNotificationSnapshot(id);
        assertThat(afterUpdate.scheduleVersion())
                .isEqualTo(before.scheduleVersion() + 1);
        assertThat(afterClose.status()).isEqualTo("CLOSED");
        assertThat(afterClose.scheduleVersion())
                .isEqualTo(afterUpdate.scheduleVersion());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox "
                        + "WHERE aggregate_id = ? AND event_type = 'EventUpdated'",
                Integer.class, id
        )).isEqualTo(1);
        String json = jdbc.queryForObject(
                "SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                String.class, id, "EventUpdated"
        );
        var payload = decoded(json).get("payload");

        assertThat(payload.get("scheduleVersion").asLong())
                .isEqualTo(afterClose.scheduleVersion());
        assertThat(payload.get("eventVersion").asLong())
                .isEqualTo(afterUpdate.eventVersion());
    }

    @Test
    void refusedTransitionCreatesNoRow() {
        UUID id = draft();

        assertThatThrownBy(() -> service.close(id, "org", false, "corr"))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ?",
                Integer.class, id
        )).isZero();
    }

    @Test
    void failedKafkaSendIsRetriedWithSameEventId() {
        UUID id = draft();
        service.publish(id, "org", false, "corr");

        UUID eventId = jdbc.queryForObject(
                "SELECT event_id FROM event_outbox WHERE aggregate_id = ?",
                UUID.class, id
        );

        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);

        @SuppressWarnings("unchecked")
        SendResult<String, String> ack = mock(SendResult.class);

        @SuppressWarnings("unchecked")
        SendResult<String, String> noAck = mock(SendResult.class);

        var metadata = mock(RecordMetadata.class);
        when(metadata.hasOffset()).thenReturn(true);
        when(ack.getRecordMetadata()).thenReturn(metadata);
        when(noAck.getRecordMetadata()).thenReturn(mock(RecordMetadata.class));

        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(
                CompletableFuture.failedFuture(new RuntimeException("broker down")),
                CompletableFuture.completedFuture(noAck),
                CompletableFuture.completedFuture(ack)
        );

        var publisher = new EventOutboxPublisher(jdbc, kafka, "pub-test", "close-test", "updated-test");        String publishedAtQuery = "SELECT published_at FROM event_outbox WHERE event_id = ?";

        assertThatThrownBy(publisher::publishNext).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject(publishedAtQuery, OffsetDateTime.class, eventId)).isNull();

        assertThatThrownBy(publisher::publishNext).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject(publishedAtQuery, OffsetDateTime.class, eventId)).isNull();

        publisher.publishNext();
        assertThat(jdbc.queryForObject(publishedAtQuery, OffsetDateTime.class, eventId)).isNotNull();

        var payload = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(3)).send(eq("pub-test"), eq(id.toString()), payload.capture());
        assertThat(payload.getAllValues()).hasSize(3).containsOnly(payload.getValue());
        assertThat(payload.getValue()).contains(eventId.toString());
    }

    @Test
    void publishWithoutCorrelationIdGeneratesCanonicalUuid() {
        UUID id = draft();
        service.publish(id, "org", false, null);
        em.flush();

        String json = jdbc.queryForObject(
                "SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ?",
                String.class, id
        );
        String correlationId = decoded(json).get("correlationId").asText();

        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
    }
    @Test
    void publishedTierOnlyIncreasesWithoutLosingCommittedSeats() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        var tier = em.createQuery("select t from TicketTier t where t.event.id = :id", com.ticketflow.eventservice.persistence.TicketTier.class).setParameter("id", id).getSingleResult();
        tier.reserve(10);
        em.flush();
        var increased = service.updateDraftTier(id, tier.getId(), new CreateEventRequest.TicketTierRequest("Standard", new BigDecimal("100"), "MAD", 70), "org", false);
        assertThat(increased.totalCapacity()).isEqualTo(70);
        assertThat(increased.availableCapacity()).isEqualTo(60);
        assertThatThrownBy(() -> service.updateDraftTier(id, tier.getId(), new CreateEventRequest.TicketTierRequest("Standard", new BigDecimal("100"), "MAD", 69), "org", false)).isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.updateDraftTier(id, tier.getId(), new CreateEventRequest.TicketTierRequest("Standard", new BigDecimal("101"), "MAD", 70), "org", false)).isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.updateDraftTier(id, tier.getId(), new CreateEventRequest.TicketTierRequest("Standard", new BigDecimal("100"), "EUR", 70), "org", false)).isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.updateDraftTier(id, tier.getId(), new CreateEventRequest.TicketTierRequest("Standard", new BigDecimal("100"), "MAD", 201), "org", false)).isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(tier.getTotalCapacity()).isEqualTo(70);
        assertThat(tier.getAvailableCapacity()).isEqualTo(60);
    }
    @Test
    void archivesClosedEndedEventWithAuditAndPrivateAccess() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        service.close(id, "org", false, "corr-c");
        em.flush();
        jdbc.update("UPDATE event SET start_date = ?, end_date = ? WHERE id = ?", java.sql.Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)), java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)), id);
        em.clear();
        var archived = service.archive(id, "org", false, "corr-a");
        em.flush();
        assertThat(archived.status()).isEqualTo("CLOSED");
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(service.getManagedEvent(id, "org", false).archivedAt()).isEqualTo(archived.archivedAt());
        assertThat(service.getNotificationSnapshot(id)).isNotNull();
        assertThatThrownBy(() -> service.getPublishedEvent(id)).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ? AND action = 'EVENT_ARCHIVE'", Integer.class, id.toString())).isEqualTo(1);

    }
    @Test
    void rejectsArchiveBeforeEndAndWithoutCompletedSaga() {
        UUID id = draft();
        service.publish(id, "org", false, "corr-p");
        service.close(id, "org", false, "corr-c");
        assertThatThrownBy(() -> service.archive(id, "org", false, null)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
        em.flush();
        jdbc.update("UPDATE event SET status = 'CANCELLED' WHERE id = ?", id);
        em.clear();
        assertThatThrownBy(() -> service.archive(id, "org", false, null)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

    }

    @Test
    void refusesArchiveForLocallyCancelledEventEvenWithCancellationAudit() {
        UUID id = draft();
        service.publish(id, "org", false);
        service.cancel(id, "org", false);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_cancellation_saga WHERE event_id = ?",
                Integer.class, id
        )).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ? AND action = 'EVENT_CANCELLED'",
                Integer.class, id.toString()
        )).isEqualTo(1);
        assertThatThrownBy(() -> service.archive(id, "org", false, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void archivesCancelledOnlyAfterSagaCompletion() {
        UUID id = draft();
        em.flush();
        jdbc.update("UPDATE event SET status = 'CANCELLED' WHERE id = ?", id);
        jdbc.update("INSERT INTO event_cancellation_saga (event_id, cancellation_id, correlation_id, started_at, completed_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", id, UUID.randomUUID(), "corr");
        em.clear();
        var archived = service.archive(id, "org", false, null);
        assertThat(archived.status()).isEqualTo("CANCELLED");
        assertThat(archived.archivedAt()).isNotNull();

    }
}