package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CreateCategoryRequest;
import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.CreateVenueRequest;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import com.ticketflow.eventservice.service.EventService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "spring.config.location=classpath:application-test.properties")
@ActiveProfiles("test")
class EventReferenceAuditTest {
    @Autowired
    EventReferenceController references;
    @Autowired
    EventService events;
    @Autowired
    EntityManager entityManager;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void auditsReferenceCreatesAndUpdatesWithNumericResourceIds() {
        String correlationId = UUID.randomUUID().toString();
        var request = adminRequest(correlationId);
        var category = references.createCategory(
                new CreateCategoryRequest("audit-category", "before"), request
        ).getBody();
        references.updateCategory(
                category.id(), new CreateCategoryRequest("audit-category-updated", null), request
        );
        var venue = references.createVenue(
                new CreateVenueRequest("audit-venue", "old address", "old city", 100), request
        ).getBody();
        references.updateVenue(
                venue.id(), new CreateVenueRequest("audit-venue", "new address", "new city", 80), request
        );

        assertAudit(category.id(), "CATEGORY_CREATE", correlationId, "audit-category");
        assertAudit(category.id(), "CATEGORY_UPDATE", correlationId, "audit-category-updated");
        assertAudit(venue.id(), "VENUE_CREATE", correlationId, "old address");
        assertAudit(venue.id(), "VENUE_UPDATE", correlationId, "new address");
    }

    @Test
    void rejectsDuplicateCategoryNamesForPostAndPutWithoutChangingOrAuditingTheTarget() {
        String suffix = UUID.randomUUID().toString();
        String duplicateName = "duplicate-category-" + suffix;
        var existing = references.createCategory(
                new CreateCategoryRequest(duplicateName, "existing"),
                adminRequest("duplicate-create")
        ).getBody();
        var target = references.createCategory(
                new CreateCategoryRequest("target-category-" + suffix, "before"),
                adminRequest("duplicate-update")
        ).getBody();

        assertThatThrownBy(() -> references.createCategory(
                new CreateCategoryRequest(duplicateName, "duplicate"),
                adminRequest("duplicate-create")
        )).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

        assertThatThrownBy(() -> references.updateCategory(
                target.id(), new CreateCategoryRequest(duplicateName, "after"),
                adminRequest("duplicate-update")
        )).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE name = ?",
                Long.class, duplicateName
        )).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT name || ':' || description FROM category WHERE id = ?",
                String.class, target.id()
        )).isEqualTo("target-category-" + suffix + ":before");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ? AND action = 'CATEGORY_UPDATE'",
                Long.class, target.id().toString()
        )).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ? AND action = 'CATEGORY_CREATE'",
                Long.class, existing.id().toString()
        )).isEqualTo(1);
    }

    @Test
    @Transactional
    void refusesLocationChangesForPublishedAndUnfinishedClosedEventsButAllowsCapacityChanges() {
        Category category = new Category("venue-guard-" + UUID.randomUUID(), "test");
        Venue venue = new Venue("venue-guard", "address", "city", 100);
        entityManager.persist(category);
        entityManager.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var request = new CreateEventRequest(
                "venue guard event", null, category.getId(), venue.getId(), start,
                start.plus(2, ChronoUnit.HOURS), null,
                List.of(new CreateEventRequest.TicketTierRequest(
                        "Standard", new BigDecimal("50"), "MAD", 50
                ))
        );
        UUID eventId = events.createDraftResponse(request, "organizer").id();
        events.publish(eventId, "organizer", false);

        assertThatThrownBy(() -> references.updateVenue(
                venue.getId(),
                new CreateVenueRequest("renamed", "address", "city", 100),
                adminRequest(null)
        )).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> references.updateVenue(
                venue.getId(),
                new CreateVenueRequest("venue-guard", "new address", "city", 100),
                adminRequest(null)
        )).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

        events.close(eventId, "organizer", false);
        assertThatThrownBy(() -> references.updateVenue(
                venue.getId(),
                new CreateVenueRequest("venue-guard", "address", "new city", 100),
                adminRequest(null)
        )).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

        var updated = references.updateVenue(
                venue.getId(),
                new CreateVenueRequest("venue-guard", "address", "city", 80),
                adminRequest(null)
        );
        assertThat(updated.capacity()).isEqualTo(80);
        assertThat(updated.name()).isEqualTo("venue-guard");
    }

    @Test
    void rollsBackReferenceEventTierAndAuditWritesTogether() {
        String suffix = UUID.randomUUID().toString();
        var categoryId = new long[1];
        var venueId = new long[1];
        var eventId = new UUID[1];
        var tierId = new UUID[1];
        var transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            var category = references.createCategory(
                    new CreateCategoryRequest("rollback-category-" + suffix, "test"),
                    adminRequest("rollback-correlation")
            ).getBody();
            var venue = references.createVenue(
                    new CreateVenueRequest("rollback-venue-" + suffix, "address", "city", 100),
                    adminRequest("rollback-correlation")
            ).getBody();
            categoryId[0] = category.id();
            venueId[0] = venue.id();
            Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
            var response = events.createDraftResponse(new CreateEventRequest(
                    "rollback event", null, category.id(), venue.id(), start,
                    start.plus(2, ChronoUnit.HOURS), null,
                    List.of(new CreateEventRequest.TicketTierRequest(
                            "Standard", new BigDecimal("10"), "MAD", 10
                    ))
            ), "rollback-actor");
            eventId[0] = response.id();
            tierId[0] = response.tiers().getFirst().id();
            status.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE name = ?",
                Long.class, "rollback-category-" + suffix
        )).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM venue WHERE name = ?",
                Long.class, "rollback-venue-" + suffix
        )).isZero();
        for (String id : List.of(
                Long.toString(categoryId[0]), Long.toString(venueId[0]),
                eventId[0].toString(), tierId[0].toString()
        )) {
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM event_audit_log WHERE resource_id = ?",
                    Long.class, id
            )).isZero();
        }
    }

    private void assertAudit(Long resourceId, String action, String correlationId, String value) {
        var row = jdbc.queryForMap(
                "SELECT actor, action, resource_id, occurred_at, correlation_id, old_values, new_values "
                        + "FROM event_audit_log WHERE resource_id = ? AND action = ?",
                resourceId.toString(), action
        );
        assertThat(row.get("actor")).isEqualTo("admin-sub");
        assertThat(row.get("resource_id").toString()).isEqualTo(resourceId.toString());
        assertThat(row.get("occurred_at")).isNotNull();
        assertThat(row.get("correlation_id")).isEqualTo(correlationId);
        assertThat(row.get("new_values").toString()).contains(value);
        if (action.endsWith("_UPDATE")) {
            assertThat(row.get("old_values")).isNotNull();
        }
    }

    private static MockHttpServletRequest adminRequest(String correlationId) {
        var request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "admin-sub");
        if (correlationId != null) {
            request.addHeader("X-Correlation-Id", correlationId);
        }
        return request;
    }
}
