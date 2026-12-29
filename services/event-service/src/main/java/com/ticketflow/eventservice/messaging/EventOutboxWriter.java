package com.ticketflow.eventservice.messaging;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

@Component
public class

EventOutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public EventOutboxWriter(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID aggregateId, String type, String status, String correlationId) {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();

        var message = new EventLifecycleMessage(
                eventId,
                type,
                1,
                now,
                aggregateId,
                normalizeCorrelationId(correlationId),
                new EventLifecycleMessage.Payload(status)
        );

        insert(eventId, aggregateId, type, message, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void appendUpdated(
            UUID aggregateId,
            long eventVersion,
            long scheduleVersion,
            Map<String, Object> changes,
            String correlationId
    ) {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();
        String type = "EventUpdated";

        var message = Map.of(
                "eventId", eventId,
                "eventType", type,
                "schemaVersion", 1,
                "occurredAt", now.toString(),
                "aggregateId", aggregateId,
                "correlationId", normalizeCorrelationId(correlationId),
                "payload", Map.of(
                        "eventVersion", eventVersion,
                        "scheduleVersion", scheduleVersion,
                        "changes", changes
                )
        );

        insert(eventId, aggregateId, type, message, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCancellation(UUID aggregateId, UUID cancellationId, String correlationId, boolean completed) {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();
        String type = completed ? "EventCancelled" : "EventCancellationRequested";
        Map<String, Object> payload = completed
                ? Map.of("status", "CANCELLED", "cancellationId", cancellationId)
                : Map.of("eventId", aggregateId, "cancellationId", cancellationId);
        var message = Map.of("eventId", eventId, "eventType", type, "schemaVersion", 1,
                "occurredAt", now.toString(), "aggregateId", aggregateId,
                "correlationId", correlationId, "payload", payload);
        insert(eventId, aggregateId, type, message, now);
    }

    private void insert(
            UUID eventId,
            UUID aggregateId,
            String type,
            Object message,
            Instant createdAt
    ) {
        jdbc.update(
                """
                INSERT INTO event_outbox (event_id, aggregate_id, event_type, payload, created_at)
                VALUES (?, ?, ?, CAST(? AS jsonb), ?)
                """,
                eventId,
                aggregateId,
                type,
                mapper.writeValueAsString(message),
                createdAt.atOffset(ZoneOffset.UTC)
        );
    }

    private static String normalizeCorrelationId(String correlationId) {
        if (correlationId != null) {
            try {
                UUID parsed = UUID.fromString(correlationId);
                if (parsed.toString().equalsIgnoreCase(correlationId)) {
                    return correlationId;
                }
            } catch (IllegalArgumentException ignored) {
                // La valeur fournie est invalide. Un UUID sera généré.
            }
        }
        return UUID.randomUUID().toString();
    }
}