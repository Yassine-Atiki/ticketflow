package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.messaging.EventOutboxPublisher;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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
    tools.jackson.databind.ObjectMapper mapper;

    private tools.jackson.databind.JsonNode decoded(String json) {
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
        UUID id = service.createDraft("Concert", "Description", category.getId(), venue.getId(), start, start.plus(2, ChronoUnit.HOURS), null, "org");
        em.flush();
        return id;
    }

    @Test
    void publishWritesOutboxAndCorrelation() {
        UUID id = draft();
        service.publish(id, "org", false, "550E8400-E29B-41D4-A716-446655440000");
        em.flush();
        var row = jdbc.queryForMap("SELECT event_type, payload, published_at FROM event_outbox WHERE aggregate_id = ?", id);
        assertThat(row.get("EVENT_TYPE")).isEqualTo("EventPublished");
        assertThat(row.get("PUBLISHED_AT")).isNull();
        String json = jdbc.queryForObject("SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ?", String.class, id);
        var message = decoded(json);
        assertThat(message.get("eventType").asText()).isEqualTo("EventPublished");
        assertThat(message.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(message.get("aggregateId").asText()).isEqualTo(id.toString());
        assertThat(message.get("correlationId").asText()).isEqualTo("550E8400-E29B-41D4-A716-446655440000");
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
        assertThat(jdbc.queryForList("SELECT event_type FROM event_outbox WHERE aggregate_id = ? ORDER BY sequence_id", String.class, id)).containsExactly("EventPublished", "EventClosed");
        String json = jdbc.queryForObject("SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ? AND event_type = ?", String.class, id, "EventClosed");
        var message = decoded(json);
        assertThat(message.get("eventType").asText()).isEqualTo("EventClosed");
        assertThat(UUID.fromString(message.get("correlationId").asText()).toString()).isEqualTo(message.get("correlationId").asText());
        assertThat(message.get("payload").get("status").asText()).isEqualTo("CLOSED");
    }

    @Test
    void refusedTransitionCreatesNoRow() {
        UUID id = draft();
        assertThatThrownBy(() -> service.close(id, "org", false, "corr")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox WHERE aggregate_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void failedKafkaSendIsRetriedWithSameEventId() {
        UUID id = draft();
        service.publish(id, "org", false, "corr");
        UUID eventId = jdbc.queryForObject("SELECT event_id FROM event_outbox WHERE aggregate_id = ?", UUID.class, id);
        @SuppressWarnings("unchecked") KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        @SuppressWarnings("unchecked") org.springframework.kafka.support.SendResult<String, String> ack = mock(org.springframework.kafka.support.SendResult.class);
        @SuppressWarnings("unchecked") org.springframework.kafka.support.SendResult<String, String> noAck = mock(org.springframework.kafka.support.SendResult.class);
        var metadata = mock(org.apache.kafka.clients.producer.RecordMetadata.class);
        when(metadata.hasOffset()).thenReturn(true);
        when(ack.getRecordMetadata()).thenReturn(metadata);
        when(noAck.getRecordMetadata()).thenReturn(mock(org.apache.kafka.clients.producer.RecordMetadata.class));
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")), CompletableFuture.completedFuture(noAck), CompletableFuture.completedFuture(ack));
        var publisher = new EventOutboxPublisher(jdbc, kafka, "pub-test", "close-test");
        assertThatThrownBy(publisher::publishNext).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT published_at FROM event_outbox WHERE event_id = ?", java.time.OffsetDateTime.class, eventId)).isNull();
        assertThatThrownBy(publisher::publishNext).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT published_at FROM event_outbox WHERE event_id = ?", java.time.OffsetDateTime.class, eventId)).isNull();
        publisher.publishNext();
        assertThat(jdbc.queryForObject("SELECT published_at FROM event_outbox WHERE event_id = ?", java.time.OffsetDateTime.class, eventId)).isNotNull();
        var payload = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(kafka, times(3)).send(eq("pub-test"), eq(id.toString()), payload.capture());
        assertThat(payload.getAllValues()).hasSize(3).containsOnly(payload.getValue());
        assertThat(payload.getValue()).contains(eventId.toString());
    }

    @Test
    void publishWithoutCorrelationIdGeneratesCanonicalUuid() {
        UUID id = draft();
        service.publish(id, "org", false, null);
        em.flush();
        String json = jdbc.queryForObject("SELECT CAST(payload AS varchar) FROM event_outbox WHERE aggregate_id = ?", String.class, id);
        String correlationId = decoded(json).get("correlationId").asText();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
    }
}
