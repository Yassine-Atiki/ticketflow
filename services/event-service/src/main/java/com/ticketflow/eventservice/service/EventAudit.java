package com.ticketflow.eventservice.service;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.core.JacksonException;

import java.util.UUID;
import java.util.List;

@org.springframework.stereotype.Component
public class EventAudit {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final tools.jackson.databind.ObjectMapper mapper;

    EventAudit(org.springframework.jdbc.core.JdbcTemplate jdbc, tools.jackson.databind.ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;

    }

    public static String correlationId(String supplied) {
        String value = supplied;
        if (value == null && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            value = attrs.getRequest().getHeader("X-Correlation-Id");
        }
        if (value != null && value.length() == 36) {
            try {
                if (UUID.fromString(value).toString().equalsIgnoreCase(value)) return value;
            } catch (IllegalArgumentException ignored) {
                // Never log untrusted header values.
            }
        }
        return UUID.randomUUID().toString();
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void success(String action, UUID resourceId, String actor, String correlationId, java.util.Map<String, Object> before, java.util.Map<String, Object> after) {
        success(action, resourceId.toString(), actor, correlationId, before, after);
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void success(String action, String resourceId, String actor, String correlationId, java.util.Map<String, Object> before, java.util.Map<String, Object> after) {
        jdbc.update("INSERT INTO event_audit_log (id, actor, action, resource_id, occurred_at, correlation_id, old_values, new_values) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), actor == null ? "unknown" : actor, action, resourceId, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC), correlationId(correlationId), before == null ? null : mapper.writeValueAsString(before), after == null ? null : mapper.writeValueAsString(after));

    }

    public boolean hasCancellationCompletionEvidence(UUID eventId) {
        List<String[]> transitions = jdbc.query("""
                SELECT old_values, new_values
                FROM event_audit_log
                WHERE resource_id = ? AND action = 'EVENT_CANCELLED'
                """, (result, row) -> new String[]{
                result.getString("old_values"), result.getString("new_values")
        }, eventId.toString());

        for (String[] transition : transitions) {
            if (transition[0] == null || transition[1] == null) {
                continue;
            }
            try {
                String previousStatus = mapper.readTree(transition[0]).path("status").asText();
                String currentStatus = mapper.readTree(transition[1]).path("status").asText();
                if ("CANCELLED".equals(currentStatus)
                        && ("PUBLISHED".equals(previousStatus)
                        || "CANCELLATION_PENDING".equals(previousStatus))) {
                    return true;
                }
            } catch (JacksonException error) {
                throw new IllegalStateException(
                        "Impossible de vérifier la trace durable d'annulation.", error
                );
            }
        }
        return false;
    }

    static java.util.Map<String, Object> eventState(com.ticketflow.eventservice.persistence.Event event) {
        var state = new java.util.LinkedHashMap<String, Object>();
        state.put("status", event.getStatus());
        state.put("title", event.getTitle());
        state.put("description", event.getDescription());
        state.put("imageUrl", event.getImageUrl());
        state.put("organizerDisplayName", event.getOrganizerDisplayName());
        state.put("attendanceInstructions", event.getAttendanceInstructions());
        state.put("categoryId", event.getCategory().getId());
        state.put("venueId", event.getVenue().getId());
        state.put("startDate", java.util.Objects.toString(event.getStartDate(), null));
        state.put("endDate", java.util.Objects.toString(event.getEndDate(), null));
        state.put("archivedAt", java.util.Objects.toString(event.getArchivedAt(), null));
        return state;

    }

    static java.util.Map<String, Object> tierState(com.ticketflow.eventservice.persistence.TicketTier tier) {
        return java.util.Map.of("eventId", tier.getEvent().getId(), "price", tier.getPrice(), "currency", tier.getCurrency(), "totalCapacity", tier.getTotalCapacity(), "availableCapacity", tier.getAvailableCapacity(), "name", tier.getName());

    }
}
