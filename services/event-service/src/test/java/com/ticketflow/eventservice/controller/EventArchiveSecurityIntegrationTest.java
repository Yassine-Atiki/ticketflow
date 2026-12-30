package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import com.ticketflow.eventservice.service.EventService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.config.location=classpath:application-test.properties")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EventArchiveSecurityIntegrationTest {
    @Autowired
    MockMvc mockMvc;
    @Autowired
    EventService eventService;
    @Autowired
    EntityManager entityManager;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void archiveIsAuthorizedByTheLoadedSpringSecurityFilterChain() throws Exception {
        UUID ownedByOrganizer = createEndedEvent("archive-owner");
        UUID ownedBySomeoneElse = createEndedEvent("archive-admin-owner");
        UUID remainsUnarchived = createEndedEvent("archive-other-owner");
        UUID unauthenticated = createEndedEvent("archive-no-token-owner");

        mockMvc.perform(patch("/api/v1/events/{id}/archive", ownedByOrganizer)
                        .with(user("archive-owner").roles("ORGANIZER")))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/events/{id}/archive", ownedBySomeoneElse)
                        .with(user("archive-admin").roles("ADMIN")))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/events/{id}/archive", remainsUnarchived)
                        .with(user("different-organizer").roles("ORGANIZER")))
                .andExpect(status().isForbidden());
        assertThat(archivedAt(remainsUnarchived)).isNull();

        mockMvc.perform(patch("/api/v1/events/{id}/archive", unauthenticated))
                .andExpect(status().isUnauthorized());
        assertThat(archivedAt(unauthenticated)).isNull();
    }

    private UUID createEndedEvent(String owner) {
        Category category = new Category("archive-security-" + UUID.randomUUID(), "test");
        Venue venue = new Venue("archive-security-" + UUID.randomUUID(), "address", "city", 100);
        entityManager.persist(category);
        entityManager.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var event = eventService.createDraftResponse(new CreateEventRequest(
                "security archive test", null, category.getId(), venue.getId(), start,
                start.plus(2, ChronoUnit.HOURS), null,
                List.of(new CreateEventRequest.TicketTierRequest(
                        "Standard", new BigDecimal("10"), "MAD", 10
                ))
        ), owner);
        eventService.publish(event.id(), owner, false);
        eventService.close(event.id(), owner, false);
        entityManager.flush();
        jdbc.update(
                "UPDATE event SET start_date = ?, end_date = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)),
                java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)),
                event.id()
        );
        entityManager.clear();
        return event.id();
    }

    private java.sql.Timestamp archivedAt(UUID eventId) {
        return jdbc.queryForObject(
                "SELECT archived_at FROM event WHERE id = ?",
                java.sql.Timestamp.class, eventId
        );
    }
}
