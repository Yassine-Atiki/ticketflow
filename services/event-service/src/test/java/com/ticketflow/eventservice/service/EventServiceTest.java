package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.EventRepository;
import com.ticketflow.eventservice.persistence.Venue;
import com.ticketflow.eventservice.persistence.TicketTier;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import com.ticketflow.eventservice.dto.CreateEventRequest;
import java.math.BigDecimal;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.UUID;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.ticketflow.eventservice.controller.EventController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.time.LocalDate;
import java.time.ZoneId;
import com.ticketflow.eventservice.dto.CapacityRequest;

@SpringBootTest(
        properties = "spring.config.location=classpath:/application-test.properties"
)
@ActiveProfiles("test")
@Transactional
class EventServiceTest {

    @Autowired
    private EventService eventService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CapacityService capacityService;

    @Test
    void creeUnBrouillonAvecDesDonneesValides() {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant startDate = Instant.now().plus(7, ChronoUnit.DAYS);

        var eventId = eventService.createDraft(
                "Concert Jazz", "Un concert à Casablanca",
                category.getId(), venue.getId(),
                startDate, startDate.plus(2, ChronoUnit.HOURS),
                null, "organisateur-test"
        );

        entityManager.flush();
        entityManager.clear();

        assertThat(eventRepository.findById(eventId))
                .hasValueSatisfying(event -> assertThat(event.getStatus()).isEqualTo("DRAFT"));
    }

    @Test
    void refuseUneDateDeFinAnterieureAuDebut() {
        Instant startDate = Instant.now().plus(7, ChronoUnit.DAYS);

        assertThatThrownBy(() -> eventService.createDraft(
                "Concert Jazz", null, 1L, 1L,
                startDate, startDate.minus(1, ChronoUnit.HOURS),
                null, "organisateur-test"
        ))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(422));
    }
    @Test
    void enregistreUnTarifAvecLeBrouillon() {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant startDate = Instant.now().plus(7, ChronoUnit.DAYS);
        var standard = new CreateEventRequest.TicketTierRequest(
                "Standard", new BigDecimal("150.00"), "MAD", 100
        );
        var request = new CreateEventRequest(
                "Concert Jazz",
                null,
                category.getId(),
                venue.getId(),
                startDate,
                startDate.plus(2, ChronoUnit.HOURS),
                null,
                List.of(standard)
        );

        var response = eventService.createDraftResponse(request, "organisateur-test");

        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo("DRAFT");
        assertThat(response.title()).isEqualTo(request.title());
        assertThat(response.category().id()).isEqualTo(category.getId());
        assertThat(response.venue().id()).isEqualTo(venue.getId());
        assertThat(response.tiers()).singleElement().satisfies(tier -> {
            assertThat(tier.id()).isNotNull();
            assertThat(tier.name()).isEqualTo("Standard");
            assertThat(tier.availableCapacity()).isEqualTo(100);
        });

        entityManager.flush();
        entityManager.clear();

        Object[] savedTier = (Object[]) entityManager.createNativeQuery("""
            SELECT name, price, currency, total_capacity, available_capacity
            FROM ticket_tier
            WHERE event_id = :eventId
            """)
                .setParameter("eventId", response.id())
                .getSingleResult();

        assertThat(savedTier[0]).isEqualTo("Standard");
        assertThat((BigDecimal) savedTier[1]).isEqualByComparingTo("150.00");
        assertThat(savedTier[2]).isEqualTo("MAD");
        assertThat(savedTier[3]).isEqualTo(100);
        assertThat(savedTier[4]).isEqualTo(100);
    }
    @Test
    void enregistreLeStatutPublishedEnBase() {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);

        var eventId = eventService.createDraft(
                "Concert Jazz", null,
                category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS),
                null, "organisateur-test"
        );
        ajouterTarif(eventId, "80");
        entityManager.flush();
        entityManager.clear();

        var response = eventService.publish(eventId, "organisateur-test", false);

        assertThat(response.id()).isEqualTo(eventId);
        assertThat(response.status()).isEqualTo("PUBLISHED");

        entityManager.flush();
        entityManager.clear();

        assertThat(eventRepository.findById(eventId))
                .hasValueSatisfying(event ->
                        assertThat(event.getStatus()).isEqualTo("PUBLISHED"));
    }
    @Test
    void publieLeBrouillonViaLaRouteHttp() throws Exception {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft(
                "Concert Jazz", null,
                category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS),
                null, "organisateur-test"
        );
        ajouterTarif(eventId, "80");
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();
        String route = "/api/v1/events/{id}/publish";

        // Un autre organisateur ne peut pas publier ce brouillon.
        mvc.perform(patch(route, eventId)
                        .principal(() -> "autre-organisateur")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isForbidden());

        // Le créateur peut le publier et reçoit les détails dans le JSON.
        mvc.perform(patch(route, eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.title").value("Concert Jazz"))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // Une deuxième publication est refusée.
        mvc.perform(patch(route, eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isConflict());
    }

    @Test
    void archiveRequiresOwnerOrAdminAndAuthenticatedRequest() throws Exception {
        UUID ownerEventId = createEndedClosedEvent("organisateur-test");
        UUID adminEventId = createEndedClosedEvent("autre-proprietaire");
        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .setControllerAdvice(new com.ticketflow.eventservice.controller.EventErrors())
                .build();
        String route = "/api/v1/events/{id}/archive";

        mvc.perform(patch(route, ownerEventId))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch(route, ownerEventId)
                        .principal(() -> "autre-organisateur")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isForbidden());
        mvc.perform(patch(route, ownerEventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archivedAt").isNotEmpty());
        mvc.perform(patch(route, adminEventId)
                        .principal(() -> "admin-sub")
                        .with(request -> {
                            request.addUserRole("ADMIN");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archivedAt").isNotEmpty());
    }

    private UUID createEndedClosedEvent(String owner) {
        Category category = new Category("Archive " + UUID.randomUUID(), "test");
        Venue venue = new Venue("Archive Hall", "address", "city", 100);
        entityManager.persist(category);
        entityManager.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        UUID id = eventService.createDraft(
                "Archive test", null, category.getId(), venue.getId(), start,
                start.plus(2, ChronoUnit.HOURS), null, owner
        );
        ajouterTarif(id, "80");
        eventService.publish(id, owner, false);
        eventService.close(id, owner, false);
        entityManager.flush();
        entityManager.createNativeQuery("""
                UPDATE event SET start_date = :startDate, end_date = :endDate WHERE id = :id
                """)
                .setParameter("startDate", java.sql.Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)))
                .setParameter("endDate", java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)))
                .setParameter("id", id)
                .executeUpdate();
        entityManager.clear();
        return id;
    }
    @Test
    void enregistreLeStatutClosedEnBase() throws Exception {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft(
                "Concert Jazz", null,
                category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS),
                null, "organisateur-test"
        );
        ajouterTarif(eventId, "80");
        entityManager.flush();
        entityManager.clear();

        eventService.publish(eventId, "organisateur-test", false);

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();

        mvc.perform(patch("/api/v1/events/{id}/close", eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.status").value("CLOSED"));

        entityManager.flush();
        entityManager.clear();

        assertThat(eventRepository.findById(eventId))
                .hasValueSatisfying(event ->
                        assertThat(event.getStatus()).isEqualTo("CLOSED"));
    }
    @Test
    void annuleUnEvenementPublieViaLaRouteHttp() throws Exception {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft(
                "Concert Jazz", null,
                category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS),
                null, "organisateur-test"
        );
        ajouterTarif(eventId, "80");
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();

        // Le contrat refuse l'annulation tant que l'événement est en brouillon.
        mvc.perform(patch("/api/v1/events/{id}/cancel", eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isConflict());

        eventService.publish(eventId, "organisateur-test", false);

        var tierId = entityManager.createQuery("""
                select tier.id from TicketTier tier
                where tier.event.id = :eventId
                """, UUID.class)
                .setParameter("eventId", eventId)
                .getSingleResult();

        var bookingId = UUID.randomUUID();
        capacityService.reserve(eventId, new CapacityRequest(
                bookingId, List.of(new CapacityRequest.CapacityLine(tierId, 2))
        ));

        mvc.perform(patch("/api/v1/events/{id}/cancel", eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isConflict());

        entityManager.flush();
        entityManager.clear();
        assertThat(eventRepository.findById(eventId))
                .hasValueSatisfying(event ->
                        assertThat(event.getStatus()).isEqualTo("PUBLISHED"));

        capacityService.release(eventId, bookingId);

        mvc.perform(patch("/api/v1/events/{id}/cancel", eventId)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        entityManager.flush();
        entityManager.clear();

        assertThat(eventRepository.findById(eventId))
                .hasValueSatisfying(event ->
                        assertThat(event.getStatus()).isEqualTo("CANCELLED"));
    }

    @Test
    void exposeSeulementLaFicheDesEvenementsPublies() throws Exception {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft(
                "Concert Jazz", "Concert à Casablanca", category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS), null, "organisateur-test"
        );
        var event = eventRepository.findById(eventId).orElseThrow();
        entityManager.persist(new TicketTier(
                event, "Standard", new BigDecimal("80"), "MAD", 50
        ));
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders.standaloneSetup(new EventController(eventService)).build();
        String route = "/api/v1/events/{id}";
        mvc.perform(get(route, UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mvc.perform(get(route, eventId))
                .andExpect(status().isNotFound());

        eventService.publish(eventId, "organisateur-test", false);

        mvc.perform(get(route, eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.title").value("Concert Jazz"))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.category.name").value("Musique"))
                .andExpect(jsonPath("$.venue.city").value("Casablanca"))
                .andExpect(jsonPath("$.tiers[0].name").value("Standard"));
    }
    @Test
    void filtreLeCatalogueParMotCleEtCategorie() throws Exception {
        Category musique = new Category("Musique", "Concerts");
        Category culture = new Category("Culture", "Expositions");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(musique);
        entityManager.persist(culture);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        Instant fin = debut.plus(2, ChronoUnit.HOURS);

        var concertId = eventService.createDraft(
                "Concert du soir", "Une soirée Jazz",
                musique.getId(), venue.getId(), debut, fin,
                null, "organisateur-test"
        );
        var expositionId = eventService.createDraft(
                "Exposition Jazz", null,
                culture.getId(), venue.getId(), debut, fin,
                null, "organisateur-test"
        );

        ajouterTarif(concertId, "80");
        ajouterTarif(expositionId, "80");
        eventService.publish(concertId, "organisateur-test", false);
        eventService.publish(expositionId, "organisateur-test", false);
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();

        mvc.perform(get("/api/v1/events").param("q", "JAZZ"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        mvc.perform(get("/api/v1/events")
                        .param("q", "JAZZ")
                        .param("categoryId", musique.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(concertId.toString()));
    }
    @Test
    void filtreParVilleEtPeriodePuisTrieEtPagine() throws Exception {
        Category category = new Category("Musique", "Concerts");
        Venue casa = new Venue("Salle Atlas", "Avenue des FAR", "Casablanca", 200);
        Venue rabat = new Venue("Salle du Centre", "Avenue Mohammed V", "Rabat", 200);
        entityManager.persist(category);
        entityManager.persist(casa);
        entityManager.persist(rabat);

        ZoneId zone = ZoneId.of("Africa/Casablanca");
        LocalDate jour = LocalDate.now(zone).plusDays(7);
        Instant matin = jour.atTime(10, 0).atZone(zone).toInstant();
        Instant soir = jour.atTime(20, 0).atZone(zone).toInstant();
        Instant lendemain = jour.plusDays(1).atStartOfDay(zone).toInstant();

        var matinId = creerEtPublierPourLeCatalogue(
                "Concert du matin", category, casa, matin);
        var soirId = creerEtPublierPourLeCatalogue(
                "Concert du soir", category, casa, soir);
        creerEtPublierPourLeCatalogue("Concert à Rabat", category, rabat, soir);
        creerEtPublierPourLeCatalogue("Concert du lendemain", category, casa, lendemain);
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();

        mvc.perform(get("/api/v1/events").param("minPrice", "70").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.content[0].category.name").value("Musique"));
        mvc.perform(get("/api/v1/events").param("minPrice", "90").param("maxPrice", "80"))
                .andExpect(status().isBadRequest());

        for (int page = 0; page < 2; page++) {
            var idAttendu = page == 0 ? soirId : matinId;

            mvc.perform(get("/api/v1/events")
                            .param("city", "casablanca")
                            .param("dateFrom", jour.toString())
                            .param("dateTo", jour.toString())
                            .param("sort", "startDate,desc")
                            .param("page", Integer.toString(page))
                            .param("size", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(page))
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.totalPages").value(2))
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(idAttendu.toString()));
        }
    }

    @Test
    void filtreParLieuAvantLaPaginationEtConserveLesDeuxLieuxSansFiltre() throws Exception {
        Category category = new Category("Musique catalogue", "Concerts");
        Venue chosenVenue = new Venue("Salle choisie", "Adresse 1", "Casablanca", 200);
        Venue otherVenue = new Venue("Autre salle", "Adresse 2", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(chosenVenue);
        entityManager.persist(otherVenue);

        ZoneId zone = ZoneId.of("Africa/Casablanca");
        LocalDate day = LocalDate.now(zone).plusDays(7);
        Instant firstStart = day.atTime(10, 0).atZone(zone).toInstant();
        Instant otherStart = day.atTime(15, 0).atZone(zone).toInstant();
        Instant secondStart = day.atTime(20, 0).atZone(zone).toInstant();

        var firstChosenEvent = creerEtPublierPourLeCatalogue(
                "Concert du matin choisi", category, chosenVenue, firstStart);
        var otherVenueEvent = creerEtPublierPourLeCatalogue(
                "Concert autre salle", category, otherVenue, otherStart);
        var secondChosenEvent = creerEtPublierPourLeCatalogue(
                "Concert du soir choisi", category, chosenVenue, secondStart);
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders
                .standaloneSetup(new EventController(eventService))
                .build();

        mvc.perform(get("/api/v1/events")
                        .param("city", "Casablanca")
                        .param("venueId", chosenVenue.getId().toString())
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(firstChosenEvent.toString()));

        mvc.perform(get("/api/v1/events")
                        .param("city", "Casablanca")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[*].id", org.hamcrest.Matchers.containsInAnyOrder(
                        firstChosenEvent.toString(),
                        otherVenueEvent.toString(),
                        secondChosenEvent.toString()
                )));
    }

    private java.util.UUID creerEtPublierPourLeCatalogue(
            String titre, Category category, Venue venue, Instant debut
    ) {
        var id = eventService.createDraft(
                titre, null, category.getId(), venue.getId(),
                debut, debut.plus(2, ChronoUnit.HOURS), null, "organisateur-test"
        );
        ajouterTarif(id, titre.contains("matin") ? "40" : "80");
        eventService.publish(id, "organisateur-test", false);
        return id;
    }
    private void ajouterTarif(UUID eventId, String price) {
        entityManager.persist(new TicketTier(
                eventRepository.findById(eventId).orElseThrow(), "Standard",
                new BigDecimal(price), "MAD", 50
        ));
    }

    @Test
    void refuseLaPublicationSansTarifEtGardeLeBrouillon() throws Exception {
        var category = new Category("Musique", "Concerts");
        var venue = new Venue("Atlas", "Avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);
        var start = Instant.now().plus(7, ChronoUnit.DAYS);
        var id = eventService.createDraft("Concert Jazz", null, category.getId(), venue.getId(),
                start, start.plus(2, ChronoUnit.HOURS), null, "organisateur-test");
        entityManager.flush();
        entityManager.clear();

        var mvc = MockMvcBuilders.standaloneSetup(new EventController(eventService)).build();
        mvc.perform(patch("/api/v1/events/{id}/publish", id)
                        .principal(() -> "organisateur-test")
                        .with(request -> {
                            request.addUserRole("ORGANIZER");
                            return request;
                        }))
                .andExpect(status().is(422));

        assertThat(eventRepository.findById(id).orElseThrow().getStatus()).isEqualTo("DRAFT");
        mvc.perform(get("/api/v1/events").param("q", "Jazz"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void creationRenvoieLesErreursDuContrat() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new EventController(eventService))
                .setControllerAdvice(new com.ticketflow.eventservice.controller.EventErrors())
                .build();
        var start = Instant.now().plus(7, ChronoUnit.DAYS);
        String json = """
                {"title":"Concert Jazz","categoryId":999999,"venueId":999999,
                 "startDate":"%s","endDate":"%s"}
                """;

        for (boolean invalidDates : List.of(false, true)) {
            var end = invalidDates ? start.minus(1, ChronoUnit.HOURS) : start.plus(2, ChronoUnit.HOURS);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/api/v1/events")
                            .principal(() -> "organisateur-test")
                            .with(request -> {
                                request.addUserRole("ORGANIZER");
                                return request;
                            })
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(json.formatted(start, end)))
                    .andExpect(status().is(invalidDates ? 422 : 404))
                    .andExpect(jsonPath("$.code").isNotEmpty())
                    .andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(jsonPath("$.timestamp").isNotEmpty())
                    .andExpect(jsonPath("$.path").value("/api/v1/events"));
        }
    }
    @Test
    void modificationTarifRespecteLaCapaciteEtConserveLeDernierEtatValide() {
        Category category = new Category("Musique test", "Concerts");
        Venue venue = new Venue("Salle test", "Adresse test", "Casablanca", 100);
        entityManager.persist(category);
        entityManager.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft("Concert", "Description", category.getId(), venue.getId(), start, start.plus(2, ChronoUnit.HOURS), null, "owner");
        var standard = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("Standard", new java.math.BigDecimal("100"), "MAD", 80);
        var vip = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("VIP", new java.math.BigDecimal("200"), "MAD", 20);
        eventService.addDraftTier(eventId, standard, "owner", false);
        var tier = eventService.addDraftTier(eventId, vip, "owner", false);
        var valide = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("VIP", new java.math.BigDecimal("250"), "MAD", 20);
        var changed = eventService.updateDraftTier(eventId, tier.id(), valide, "owner", false);
        assertThat(changed.totalCapacity()).isEqualTo(20);
        assertThat(changed.price()).isEqualByComparingTo("250");
        var excessif = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("VIP", new java.math.BigDecimal("300"), "MAD", 21);
        assertThatThrownBy(() -> eventService.updateDraftTier(eventId, tier.id(), excessif, "owner", false))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        entityManager.flush();
        entityManager.clear();
        var saved = entityManager.find(com.ticketflow.eventservice.persistence.TicketTier.class, tier.id());
        assertThat(saved.getTotalCapacity()).isEqualTo(20);
        assertThat(saved.getPrice()).isEqualByComparingTo("250");
    }
    @Test
    void unAutreOrganisateurNePeutPasModifierUnTarif() {
        Category category = new Category("Musique test", "Concerts");
        Venue venue = new Venue("Salle test", "Adresse test", "Casablanca", 100);
        entityManager.persist(category);
        entityManager.persist(venue);
        Instant start = Instant.now().plus(7, ChronoUnit.DAYS);
        var eventId = eventService.createDraft("Concert", "Description", category.getId(), venue.getId(), start, start.plus(2, ChronoUnit.HOURS), null, "owner");
        var initial = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("VIP", new java.math.BigDecimal("200"), "MAD", 20);
        var tier = eventService.addDraftTier(eventId, initial, "owner", false);
        var modification = new com.ticketflow.eventservice.dto.CreateEventRequest.TicketTierRequest("VIP", new java.math.BigDecimal("250"), "MAD", 20);
        int auditCallbacks = org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().size();
        assertThatThrownBy(() -> eventService.updateDraftTier(eventId, tier.id(), modification, "autre", false))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().size()).isEqualTo(auditCallbacks);
        entityManager.flush();
        entityManager.clear();
        var saved = entityManager.find(com.ticketflow.eventservice.persistence.TicketTier.class, tier.id());
        assertThat(saved.getPrice()).isEqualByComparingTo("200");
    }
}
