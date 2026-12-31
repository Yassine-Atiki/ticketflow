package com.ticketflow.eventservice.messaging;

import com.ticketflow.eventservice.dto.CapacityRequest;
import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.CreateVenueRequest;
import com.ticketflow.eventservice.controller.EventReferenceController;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import com.ticketflow.eventservice.service.CapacityService;
import com.ticketflow.eventservice.service.EventService;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

@EnabledIfEnvironmentVariable(named = "EVENT_OUTBOX_IT", matches = "true")
@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.properties",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.sql.init.mode=never",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
        "spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.consumer.enable-auto-commit=false",
        "event.cancellation.enabled=true",
        "event.outbox.publisher.enabled=false"
})
class EventCancellationSagaIntegrationTest {

    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "");
    private static final String SCHEMA = "event_saga_it_" + SUFFIX;
    private static final String GROUP = "event-saga-it-" + SUFFIX;
    private static final String PUBLISHED_TOPIC = "event.published.it-" + SUFFIX;
    private static final String REQUESTED_TOPIC = "event.cancellation.requested.it-" + SUFFIX;
    private static final String BOOKING_TOPIC = "booking.event-cancellation.completed.it-" + SUFFIX;
    private static final String DLT_TOPIC = BOOKING_TOPIC + ".DLT";
    private static final String CANCELLED_TOPIC = "event.cancelled.it-" + SUFFIX;
    private final Map<String, ArrayDeque<ConsumerRecord<String, String>>> bufferedRecords =
            new HashMap<>();

    @Autowired
    private EventService eventService;
    @Autowired
    private EventReferenceController eventReferenceController;
    @Autowired
    private CapacityService capacityService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private jakarta.persistence.EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private KafkaListenerEndpointRegistry listenerRegistry;

    @DynamicPropertySource
    static void configureInfrastructure(DynamicPropertyRegistry properties) {
        String jdbcUrl = requiredEnvironment("EVENT_IT_JDBC");
        String user = requiredEnvironment("EVENT_IT_USER");
        String password = requiredEnvironment("EVENT_IT_PASSWORD");
        String broker = requiredEnvironment("EVENT_IT_BROKER");
        String separator = jdbcUrl.contains("?") ? "&" : "?";

        try (var connection = DriverManager.getConnection(jdbcUrl, user, password);
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        } catch (Exception error) {
            throw new IllegalStateException("Could not create isolated Event integration schema.", error);
        }
        createTopics(broker);

        properties.add("spring.datasource.url", () -> jdbcUrl + separator + "currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.kafka.bootstrap-servers", () -> broker);
        properties.add("spring.kafka.consumer.group-id", () -> GROUP);
        properties.add("event.kafka.cancellation-group-id", () -> GROUP);
        properties.add("event.kafka.topics.published", () -> PUBLISHED_TOPIC);
        properties.add("event.kafka.topics.cancellation-requested", () -> REQUESTED_TOPIC);
        properties.add("event.kafka.topics.booking-cancellation-completed", () -> BOOKING_TOPIC);
        properties.add("event.kafka.topics.booking-cancellation-completed-dlt", () -> DLT_TOPIC);
        properties.add("event.kafka.topics.cancelled", () -> CANCELLED_TOPIC);
    }

    @Test
    void bookingReplyCompletesSagaAndOutboxReplayKeepsMessageIdentity() throws Exception {
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history
                WHERE version IN ('6', '7', '8', '9', '10')
                ORDER BY installed_rank
                """, String.class)).containsExactly("6", "7", "8", "9", "10");

        var publisher = new EventOutboxPublisher(
                jdbc, kafka, PUBLISHED_TOPIC, "event-it-closed-" + SUFFIX, "event-it-updated-" + SUFFIX
        );
        ReflectionTestUtils.setField(publisher, "cancellationRequestedTopic", REQUESTED_TOPIC);
        ReflectionTestUtils.setField(publisher, "cancelledTopic", CANCELLED_TOPIC);
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                "bootstrap.servers", requiredEnvironment("EVENT_IT_BROKER"),
                "group.id", GROUP + "-observer",
                "enable.auto.commit", false,
                "auto.offset.reset", "earliest",
                "key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                "value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer"
        ))) {
            var partitions = List.of(
                    new TopicPartition(PUBLISHED_TOPIC, 0),
                    new TopicPartition(REQUESTED_TOPIC, 0),
                    new TopicPartition(BOOKING_TOPIC, 0),
                    new TopicPartition(CANCELLED_TOPIC, 0)
            );
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);

            List<Long> references = new TransactionTemplate(transactionManager).execute(status -> {
                var category = new Category("Music", "Concerts");
                var venue = new Venue("Hall", "Address", "City", 50);
                entityManager.persist(category);
                entityManager.persist(venue);
                entityManager.flush();
                return List.of(category.getId(), venue.getId());
            });
            Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
            var request = new CreateEventRequest(
                    "Concert", "Description", references.get(0), references.get(1),
                    start, start.plus(2, ChronoUnit.HOURS), null,
                    List.of(new CreateEventRequest.TicketTierRequest(
                            "Standard", new BigDecimal("100"), "MAD", 10
                    ))
            );
            var draft = eventService.createDraftResponse(request, "organizer");
            var published = eventService.publish(draft.id(), "organizer", false, UUID.randomUUID().toString());
            UUID eventId = draft.id();
            UUID bookingId = UUID.randomUUID();
            var lines = List.of(new CapacityRequest.CapacityLine(
                    published.tiers().getFirst().id(), 1
            ));
            assertThat(capacityService.reserve(eventId, new CapacityRequest(bookingId, lines)).created())
                    .isTrue();

            jdbc.execute("""
                    ALTER TABLE event_audit_log
                    ADD CONSTRAINT event_audit_it_reject_cancellation
                    CHECK (action <> 'EVENT_CANCELLATION_REQUESTED')
                    """);
            try {
                assertThatThrownBy(() -> eventService.cancel(eventId, "organizer", false))
                        .isInstanceOf(DataIntegrityViolationException.class);
            } finally {
                jdbc.execute("""
                        ALTER TABLE event_audit_log
                        DROP CONSTRAINT event_audit_it_reject_cancellation
                        """);
            }
            assertThat(eventService.getNotificationSnapshot(eventId).status()).isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_cancellation_saga WHERE event_id = ?",
                    Integer.class, eventId
            )).isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                    Integer.class, eventId, "EventCancellationRequested"
            )).isZero();

            var pending = eventService.cancel(eventId, "organizer", false);
            assertThat(pending.status()).isEqualTo("CANCELLATION_PENDING");
            assertThat(eventService.cancel(eventId, "organizer", false).status())
                    .isEqualTo("CANCELLATION_PENDING");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                    Integer.class, eventId, "EventCancellationRequested"
            )).isEqualTo(1);

            assertThatThrownBy(() -> capacityService.reserve(
                    eventId, new CapacityRequest(UUID.randomUUID(), lines)
            )).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

            publisher.publishNext();
            publisher.publishNext();
            var publishedRecord = nextRecord(consumer, PUBLISHED_TOPIC);
            var requestRecord = nextRecord(consumer, REQUESTED_TOPIC);
            assertEnvelope(publishedRecord, "EventPublished", eventId);
            assertEnvelope(requestRecord, "EventCancellationRequested", eventId);

            JsonNode requested = mapper.readTree(requestRecord.value());
            UUID cancellationId = UUID.fromString(
                    requested.path("payload").path("cancellationId").asText()
            );
            String correlationId = requested.path("correlationId").asText();
            assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
            assertThat(requested.path("payload").path("eventId").asText()).isEqualTo(eventId.toString());

            jdbc.update("""
                    UPDATE event_outbox SET published_at = NULL
                    WHERE aggregate_id = ? AND event_type = 'EventCancellationRequested'
                    """, eventId);
            publisher.publishNext();
            var republishedRequest = nextRecord(consumer, REQUESTED_TOPIC);
            assertThat(mapper.readTree(republishedRequest.value()).path("eventId").asText())
                    .isEqualTo(requested.path("eventId").asText());

            assertThatThrownBy(() ->
                    eventService.completeCancellation(eventId, cancellationId, correlationId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("retenues");
            assertThat(eventService.getNotificationSnapshot(eventId).status())
                    .isEqualTo("CANCELLATION_PENDING");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                    Integer.class, eventId, "EventCancelled"
            )).isZero();

            capacityService.release(eventId, bookingId);
            String bookingMessage = bookingCompletion(eventId, cancellationId, correlationId);
            RecordMetadata bookingMetadata = kafka.send(
                    BOOKING_TOPIC, eventId.toString(), bookingMessage
            ).get(10, TimeUnit.SECONDS).getRecordMetadata();
            var bookingRecord = nextRecord(consumer, BOOKING_TOPIC);
            assertThat(bookingRecord.key()).isEqualTo(eventId.toString());
            JsonNode bookingEnvelope = mapper.readTree(bookingRecord.value());
            assertThat(bookingEnvelope.path("eventType").asText())
                    .isEqualTo("BookingEventCancellationCompleted");
            assertThat(bookingEnvelope.path("schemaVersion").asInt()).isEqualTo(1);
            assertThat(bookingEnvelope.path("aggregateId").asText()).isEqualTo(eventId.toString());
            assertThat(bookingEnvelope.path("correlationId").asText()).isEqualTo(correlationId);
            assertThat(bookingEnvelope.path("payload").path("eventId").asText())
                    .isEqualTo(eventId.toString());
            assertThat(bookingEnvelope.path("payload").path("cancellationId").asText())
                    .isEqualTo(cancellationId.toString());

            awaitStatus(eventId, "CANCELLED");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                    Integer.class, eventId, "EventCancelled"
            )).isEqualTo(1);

            publisher.publishNext();
            var cancelledRecord = nextRecord(consumer, CANCELLED_TOPIC);
            assertEnvelope(cancelledRecord, "EventCancelled", eventId);
            JsonNode cancelled = mapper.readTree(cancelledRecord.value());
            assertThat(cancelled.path("correlationId").asText()).isEqualTo(correlationId);
            assertThat(cancelled.path("payload").path("cancellationId").asText())
                    .isEqualTo(cancellationId.toString());

            RecordMetadata replayMetadata = kafka.send(
                    BOOKING_TOPIC, eventId.toString(), bookingMessage
            ).get(10, TimeUnit.SECONDS).getRecordMetadata();
            awaitCommittedOffset(bookingMetadata.offset() + 1);
            awaitCommittedOffset(replayMetadata.offset() + 1);
            assertThat(eventService.getNotificationSnapshot(eventId).status()).isEqualTo("CANCELLED");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?",
                    Integer.class, eventId, "EventCancelled"
            )).isEqualTo(1);

            var archived = eventService.archive(eventId, "organizer", false, correlationId);
            assertThat(archived.status()).isEqualTo("CANCELLED");
            assertThat(archived.archivedAt()).isNotNull();
            assertThat(eventService.getManagedEvent(eventId, "organizer", false).archivedAt())
                    .isNotNull();
            assertThat(eventService.getNotificationSnapshot(eventId)).isNotNull();
            assertThat(eventService.searchPublished(
                    null, null, null, null, null, null, null, null, 0, 100, "startDate,asc"
            ).content()).extracting(com.ticketflow.eventservice.dto.EventSummaryResponse::id)
                    .doesNotContain(eventId);
            assertThatThrownBy(() -> eventService.getPublishedEvent(eventId))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> capacityService.reserve(
                    eventId, new CapacityRequest(UUID.randomUUID(), lines)
            )).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

            List<Long> publicReferences = new TransactionTemplate(transactionManager).execute(status -> {
                var category = new Category("Public music " + SUFFIX, "Concerts");
                var venue = new Venue("Public hall " + SUFFIX, "Address", "City", 100);
                entityManager.persist(category);
                entityManager.persist(venue);
                entityManager.flush();
                return List.of(category.getId(), venue.getId());
            });
            Instant publicStart = Instant.now().plus(7, ChronoUnit.DAYS);
            var publicDraft = eventService.createDraftResponse(new CreateEventRequest(
                    "Public concert", "Description",
                    publicReferences.get(0), publicReferences.get(1),
                    publicStart, publicStart.plus(2, ChronoUnit.HOURS), null,
                    List.of(new CreateEventRequest.TicketTierRequest(
                            "Standard", new BigDecimal("100"), "MAD", 70
                    )),
                    "Community organizer", "Bring a photo ID"
            ), "organizer");
            eventService.publish(publicDraft.id(), "organizer", false);
            var publicEvent = eventService.getPublishedEvent(publicDraft.id());
            assertThat(publicEvent.organizerDisplayName()).isEqualTo("Community organizer");
            assertThat(publicEvent.attendanceInstructions()).isEqualTo("Bring a photo ID");
            assertThat(mapper.writeValueAsString(publicEvent)).doesNotContain("\"sub\"");

            var executor = Executors.newFixedThreadPool(2);
            List<Long> publishRaceReference = new TransactionTemplate(transactionManager)
                    .execute(status -> {
                        var venue = new Venue("Publish race " + SUFFIX, "Old address", "City", 30);
                        entityManager.persist(venue);
                        entityManager.flush();
                        return List.of(venue.getId());
                    });
            Instant publishRaceStart = Instant.now().plus(7, ChronoUnit.DAYS);
            var publishRaceDraft = eventService.createDraftResponse(new CreateEventRequest(
                    "Publish race event", "Description",
                    publicReferences.get(0), publishRaceReference.getFirst(),
                    publishRaceStart, publishRaceStart.plus(2, ChronoUnit.HOURS), null,
                    List.of(new CreateEventRequest.TicketTierRequest(
                            "Standard", new BigDecimal("10"), "MAD", 10
                    ))
            ), "organizer");
            var publishReady = new CountDownLatch(2);
            var publishGate = new CountDownLatch(1);
            try {
                var publish = executor.submit(() -> attemptConcurrent(
                        publishReady, publishGate,
                        () -> eventService.publish(publishRaceDraft.id(), "organizer", false)
                ));
                var updateVenue = executor.submit(() -> attemptConcurrent(
                        publishReady, publishGate,
                        () -> eventReferenceController.updateVenue(
                                publishRaceReference.getFirst(),
                                new CreateVenueRequest(
                                        "Publish race updated " + SUFFIX,
                                        "New address", "New city", 30
                                ),
                                adminRequest()
                        )
                ));
                assertThat(publishReady.await(10, TimeUnit.SECONDS)).isTrue();
                publishGate.countDown();
                assertThat(publish.get(20, TimeUnit.SECONDS)).isTrue();
                boolean venueUpdated = updateVenue.get(20, TimeUnit.SECONDS);
                var publishedAfterRace = eventService.getPublishedEvent(publishRaceDraft.id());
                assertThat(publishedAfterRace.venue().name()).isEqualTo(
                        venueUpdated ? "Publish race updated " + SUFFIX : "Publish race " + SUFFIX
                );
            } finally {
                publishGate.countDown();
            }

            var ready = new CountDownLatch(2);
            var startGate = new CountDownLatch(1);
            try {
                var tierUpdate = executor.submit(() -> attemptConcurrent(
                        ready, startGate,
                        () -> eventService.updateDraftTier(
                                publicDraft.id(), publicDraft.tiers().getFirst().id(),
                                new CreateEventRequest.TicketTierRequest(
                                        "Standard", new BigDecimal("100"), "MAD", 90
                                ),
                                "organizer", false
                        )
                ));
                var venueUpdate = executor.submit(() -> attemptConcurrent(
                        ready, startGate,
                        () -> eventReferenceController.updateVenue(
                                publicReferences.get(1),
                                new CreateVenueRequest("Public hall updated", "Address", "City", 80),
                                adminRequest()
                        )
                ));
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                startGate.countDown();
                assertThat(tierUpdate.get(20, TimeUnit.SECONDS))
                        .isNotEqualTo(venueUpdate.get(20, TimeUnit.SECONDS));
            } finally {
                startGate.countDown();
            }

            List<Long> moveTarget = new TransactionTemplate(transactionManager).execute(status -> {
                var venue = new Venue("Move target " + SUFFIX, "Original address", "City", 100);
                entityManager.persist(venue);
                entityManager.flush();
                return List.of(venue.getId());
            });
            var moveReady = new CountDownLatch(2);
            var moveGate = new CountDownLatch(1);
            try {
                var moveEvent = executor.submit(() -> attemptConcurrent(
                        moveReady, moveGate,
                        () -> eventService.updateSchedule(
                                publicDraft.id(),
                                new com.ticketflow.eventservice.dto.UpdateEventScheduleRequest(
                                        publicStart, publicStart.plus(2, ChronoUnit.HOURS),
                                        moveTarget.getFirst()
                                ),
                                "organizer", false, UUID.randomUUID().toString()
                        )
                ));
                var updateTarget = executor.submit(() -> attemptConcurrent(
                        moveReady, moveGate,
                        () -> eventReferenceController.updateVenue(
                                moveTarget.getFirst(),
                                new CreateVenueRequest(
                                        "Move target updated " + SUFFIX,
                                        "Updated address", "Updated city", 100
                                ),
                                adminRequest()
                        )
                ));
                assertThat(moveReady.await(10, TimeUnit.SECONDS)).isTrue();
                moveGate.countDown();
                assertThat(moveEvent.get(20, TimeUnit.SECONDS)).isTrue();
                boolean targetUpdated = updateTarget.get(20, TimeUnit.SECONDS);
                assertThat(eventService.getPublishedEvent(publicDraft.id()).venue().name())
                        .isEqualTo(targetUpdated
                                ? "Move target updated " + SUFFIX
                                : "Move target " + SUFFIX);
            } finally {
                moveGate.countDown();
                executor.shutdownNow();
            }
            Integer venueCapacity = jdbc.queryForObject(
                    "SELECT capacity FROM venue WHERE id = ?", Integer.class, publicReferences.get(1)
            );
            Long quota = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(total_capacity), 0) FROM ticket_tier WHERE event_id = ?",
                    Long.class, publicDraft.id()
            );
            assertThat(quota).isLessThanOrEqualTo(venueCapacity.longValue());
        } finally {
            listenerRegistry.getListenerContainers().forEach(container -> container.stop());
            deleteTopics();
            dropSchema();
        }
    }

    private boolean attemptConcurrent(
            CountDownLatch ready, CountDownLatch startGate, Runnable action
    ) throws InterruptedException {
        ready.countDown();
        if (!startGate.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("Concurrent operation was not released.");
        }

        try {
            action.run();
            return true;
        } catch (org.springframework.web.server.ResponseStatusException error) {
            if (error.getStatusCode().value() == 409) {
                return false;
            }
            throw error;
        }
    }

    private jakarta.servlet.http.HttpServletRequest adminRequest() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setUserPrincipal(() -> "event-it-admin");
        return request;
    }

    private void assertEnvelope(ConsumerRecord<String, String> record, String type, UUID eventId)
            throws Exception {
        JsonNode message = mapper.readTree(record.value());
        assertThat(record.key()).isEqualTo(eventId.toString());
        assertThat(message.path("eventType").asText()).isEqualTo(type);
        assertThat(message.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(UUID.fromString(message.path("eventId").asText())).isNotNull();
        assertThat(message.path("aggregateId").asText()).isEqualTo(eventId.toString());
    }

    private ConsumerRecord<String, String> nextRecord(
            KafkaConsumer<String, String> consumer, String topic
    ) {
        Instant deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            var buffered = bufferedRecords.computeIfAbsent(topic, ignored -> new ArrayDeque<>());
            if (!buffered.isEmpty()) {
                return buffered.removeFirst();
            }
            var records = consumer.poll(Duration.ofMillis(250));
            for (var record : records) {
                bufferedRecords.computeIfAbsent(record.topic(), ignored -> new ArrayDeque<>())
                        .addLast(record);
            }
        }
        throw new AssertionError("Timed out waiting for topic " + topic);
    }

    private String bookingCompletion(UUID eventId, UUID cancellationId, String correlationId)
            throws Exception {
        return mapper.writeValueAsString(Map.of(
                "eventId", UUID.randomUUID(),
                "eventType", "BookingEventCancellationCompleted",
                "schemaVersion", 1,
                "occurredAt", Instant.now().toString(),
                "aggregateId", eventId,
                "correlationId", correlationId,
                "payload", Map.of("eventId", eventId, "cancellationId", cancellationId)
        ));
    }

    private void awaitStatus(UUID eventId, String status) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            if (status.equals(eventService.getNotificationSnapshot(eventId).status())) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Event did not reach " + status);
    }

    private void awaitCommittedOffset(long expectedOffset) throws Exception {
        Instant deadline = Instant.now().plusSeconds(20);
        var partition = new TopicPartition(BOOKING_TOPIC, 0);
        try (var admin = AdminClient.create(Map.of(
                "bootstrap.servers", requiredEnvironment("EVENT_IT_BROKER")
        ))) {
            while (Instant.now().isBefore(deadline)) {
                var offsets = admin.listConsumerGroupOffsets(GROUP)
                        .partitionsToOffsetAndMetadata().get(2, TimeUnit.SECONDS);
                var committed = offsets.get(partition);
                if (committed != null && committed.offset() >= expectedOffset) {
                    return;
                }
                Thread.sleep(100);
            }
        }
        throw new AssertionError("Booking cancellation listener did not commit the expected offset");
    }

    private static void createTopics(String broker) {
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", broker))) {
            admin.createTopics(List.of(
                    new NewTopic(PUBLISHED_TOPIC, 1, (short) 1),
                    new NewTopic(REQUESTED_TOPIC, 1, (short) 1),
                    new NewTopic(BOOKING_TOPIC, 1, (short) 1),
                    new NewTopic(DLT_TOPIC, 1, (short) 1),
                    new NewTopic(CANCELLED_TOPIC, 1, (short) 1)
            )).all().get(20, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new IllegalStateException("Could not create isolated Event integration topics.", error);
        }
    }

    private static void deleteTopics() throws Exception {
        try (var admin = AdminClient.create(Map.of(
                "bootstrap.servers", requiredEnvironment("EVENT_IT_BROKER")
        ))) {
            admin.deleteTopics(List.of(
                    PUBLISHED_TOPIC, REQUESTED_TOPIC, BOOKING_TOPIC, DLT_TOPIC, CANCELLED_TOPIC
            )).all().get(20, TimeUnit.SECONDS);
        }
    }

    private static void dropSchema() throws Exception {
        try (var connection = DriverManager.getConnection(
                requiredEnvironment("EVENT_IT_JDBC"),
                requiredEnvironment("EVENT_IT_USER"),
                requiredEnvironment("EVENT_IT_PASSWORD")
        ); var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for this integration test.");
        }
        return value;
    }
}
