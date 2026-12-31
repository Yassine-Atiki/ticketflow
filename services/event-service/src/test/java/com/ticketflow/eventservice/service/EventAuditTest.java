package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import com.ticketflow.eventservice.persistence.EventRepository;
import com.ticketflow.eventservice.dto.CreateEventRequest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.config.location=classpath:application-test.properties")
@ActiveProfiles("test")
class EventAuditTest {
    @Autowired
    EventService service;
    @Autowired
    EventRepository events;
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager tm;

    private UUID create(boolean rollback) {
        return new TransactionTemplate(tm).execute(status -> {
            String suffix = UUID.randomUUID().toString();
            Category category = new Category("audit-" + suffix, "test");
            Venue venue = new Venue("audit-" + suffix, "address", "city", 100);
            em.persist(category);
            em.persist(venue);
            Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
            UUID id = service.createDraft("audit test", "description", category.getId(), venue.getId(), start, start.plus(2, ChronoUnit.HOURS), null, "subject");
            if (rollback) status.setRollbackOnly();
            return id;
        });
    }

    @Test
    void commitPersistsEventAndTrace() {
        UUID id = create(false);
        assertThat(events.existsById(id)).isTrue();
        var row = jdbc.queryForMap("SELECT * FROM event_audit_log WHERE resource_id = ?", id.toString());
        assertThat(row.get("action")).isEqualTo("EVENT_CREATE");
        assertThat(row.get("actor")).isEqualTo("subject");
        assertThat(row.get("id")).isNotNull();
        assertThat(row.get("occurred_at")).isNotNull();
        assertThat(UUID.fromString(row.get("correlation_id").toString())).isNotNull();
        assertThat(row.get("old_values")).isNull();
        assertThat(row.get("new_values").toString()).contains("audit test", "DRAFT");
    }

    @Test
    void rollbackRemovesEventAndTrace() {
        UUID id = create(true);
        assertThat(events.existsById(id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ?", Long.class, id.toString())).isZero();
    }

    @Test
    @Transactional
    void auditsEveryInitialTierWithTheEventActorAndCorrelationId() {
        String suffix = UUID.randomUUID().toString();
        Category category = new Category("audit-tier-" + suffix, "test");
        Venue venue = new Venue("audit-tier-" + suffix, "address", "city", 100);
        em.persist(category);
        em.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var response = service.createDraftResponse(new CreateEventRequest(
                "audited tier event", null, category.getId(), venue.getId(), start,
                start.plus(2, ChronoUnit.HOURS), null,
                List.of(new CreateEventRequest.TicketTierRequest(
                        "Standard", new BigDecimal("25"), "MAD", 20
                ))
        ), "tier-actor");
        em.flush();

        var eventAudit = jdbc.queryForMap(
                "SELECT actor, correlation_id FROM event_audit_log WHERE resource_id = ? AND action = 'EVENT_CREATE'",
                response.id().toString()
        );
        var tierAudit = jdbc.queryForMap(
                "SELECT actor, action, resource_id, occurred_at, correlation_id, old_values, new_values "
                        + "FROM event_audit_log WHERE resource_id = ? AND action = 'TIER_CREATE'",
                response.tiers().getFirst().id().toString()
        );
        assertThat(eventAudit.get("actor")).isEqualTo("tier-actor");
        assertThat(tierAudit.get("actor")).isEqualTo("tier-actor");
        assertThat(tierAudit.get("action")).isEqualTo("TIER_CREATE");
        assertThat(tierAudit.get("occurred_at")).isNotNull();
        assertThat(tierAudit.get("correlation_id")).isEqualTo(eventAudit.get("correlation_id"));
        assertThat(tierAudit.get("old_values")).isNull();
        assertThat(tierAudit.get("new_values").toString()).contains("25", response.id().toString());
    }

    @Test
    void invalidCorrelationIsReplaced() {
        String id = EventAudit.correlationId("secret");
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);
        assertThat(id).doesNotContain("secret");
    }
}