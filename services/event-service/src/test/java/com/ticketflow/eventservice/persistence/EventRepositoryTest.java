package com.ticketflow.eventservice.persistence;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        properties = "spring.config.location=classpath:/application-test.properties"
)
@ActiveProfiles("test")
@Transactional
class EventRepositoryTest {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void enregistreEtRelitUnEvenementEnBrouillon() {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant startDate = Instant.now().plus(7, ChronoUnit.DAYS);
        Event event = new Event(
                "Concert Jazz",
                "Un concert à Casablanca",
                category,
                venue,
                startDate,
                startDate.plus(2, ChronoUnit.HOURS),
                null,
                "organisateur-test"
        );

        var eventId = eventRepository.saveAndFlush(event).getId();
        entityManager.clear();

        Event savedEvent = eventRepository.findById(eventId).orElseThrow();
        assertThat(savedEvent.getStatus()).isEqualTo("DRAFT");
    }
    @Test
    void retrouveSeulementLesEvenementsPublies() {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue(
                "Salle Atlas", "12 avenue des FAR", "Casablanca", 200
        );
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);
        Instant fin = debut.plus(2, ChronoUnit.HOURS);

        Event brouillon = new Event(
                "Concert en préparation", null, category, venue,
                debut, fin, null, "organisateur-test"
        );
        Event publie = new Event(
                "Concert Jazz", null, category, venue,
                debut, fin, null, "organisateur-test"
        );
        publie.publish();

        entityManager.persist(brouillon);
        entityManager.persist(publie);
        entityManager.flush();
        entityManager.clear();

        var resultat = eventRepository.findByStatus(
                "PUBLISHED", PageRequest.of(0, 20)
        );

        assertThat(resultat.getTotalElements()).isEqualTo(1);
        assertThat(resultat.getContent())
                .extracting(Event::getId)
                .containsExactly(publie.getId());
    }
    @Test
    void combineLesFiltresDuCataloguePublic() {
        Category category = new Category("Musique", "Concerts");
        Venue casa = new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200);
        Venue rabat = new Venue("Salle du Centre", "10 avenue Mohammed V", "Rabat", 200);

        entityManager.persist(category);
        entityManager.persist(casa);
        entityManager.persist(rabat);

        Instant debut = Instant.parse("2030-05-10T18:00:00Z");
        Instant fin = debut.plus(2, ChronoUnit.HOURS);

        Event concertCasa = new Event(
                "Concert du soir", "Une soirée Jazz", category, casa,
                debut, fin, null, "organisateur-test"
        );
        concertCasa.publish();
        entityManager.persist(concertCasa);

        Event concertRabat = new Event(
                "Concert Jazz", null, category, rabat,
                debut, fin, null, "organisateur-test"
        );
        concertRabat.publish();
        entityManager.persist(concertRabat);

        Event brouillonCasa = new Event(
                "Concert Jazz en préparation", null, category, casa,
                debut, fin, null, "organisateur-test"
        );
        entityManager.persist(brouillonCasa);

        Event concertHorsPeriode = new Event(
                "Concert Jazz", null, category, casa,
                debut.plus(10, ChronoUnit.DAYS), fin.plus(10, ChronoUnit.DAYS),
                null, "organisateur-test"
        );
        concertHorsPeriode.publish();
        entityManager.persist(concertHorsPeriode);

        entityManager.flush();
        entityManager.clear();

        var filtres = EventCatalogSpecification.publishedMatching(
                "JAZZ", category.getId(), null, "casablanca",
                Instant.parse("2030-05-10T00:00:00Z"),
                Instant.parse("2030-05-11T00:00:00Z")
        );

        var resultat = eventRepository.findAll(filtres, PageRequest.of(0, 20));

        assertThat(resultat.getTotalElements()).isEqualTo(1);
        assertThat(resultat.getContent())
                .extracting(Event::getId)
                .containsExactly(concertCasa.getId());
    }
}