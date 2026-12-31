package com.ticketflow.eventservice.persistence;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventTest {

    @Test
    void publieUnBrouillon() {
        Event event = nouveauBrouillon();

        event.publish();

        assertThat(event.getStatus()).isEqualTo("PUBLISHED");
    }

    @Test
    void refuseDePublierDeuxFoisLeMemeEvenement() {
        Event event = nouveauBrouillon();
        event.publish();

        assertThatThrownBy(event::publish)
                .isInstanceOf(IllegalStateException.class);

        assertThat(event.getStatus()).isEqualTo("PUBLISHED");
    }

    @Test
    void fermeUnEvenementPublie() {
        Event event = nouveauBrouillon();
        event.publish();

        event.close();

        assertThat(event.getStatus()).isEqualTo("CLOSED");
    }
    @Test
    void conserveLaVersionDuPlanningApresLaFermeture() {
        Event event = nouveauBrouillon();
        event.publish();
        long versionAvantModification = event.getScheduleVersion();

        event.updateSchedule(
                event.getStartDate().plusSeconds(3600),
                event.getEndDate().plusSeconds(3600),
                event.getVenue()
        );

        long versionApresModification = event.getScheduleVersion();
        assertThat(versionApresModification).isEqualTo(versionAvantModification + 1);

        event.close();

        assertThat(event.getStatus()).isEqualTo("CLOSED");
        assertThat(event.getScheduleVersion()).isEqualTo(versionApresModification);
    }

    @Test
    void refuseDeFermerUnBrouillon() {
        Event event = nouveauBrouillon();

        assertThatThrownBy(event::close)
                .isInstanceOf(IllegalStateException.class);

        assertThat(event.getStatus()).isEqualTo("DRAFT");
    }
    @Test
    void annuleUnEvenementPublie() {
        Event event = nouveauBrouillon();
        event.publish();

        event.cancel();

        assertThat(event.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void annuleUnEvenementFermeAvantSonDebut() {
        Event event = nouveauBrouillon();
        event.publish();
        event.close();

        event.cancel();

        assertThat(event.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void refuseDannulerUnEvenementFermeApresSonDebut() {
        Event event = nouveauBrouillon();
        event.publish();
        event.close();
        event.updateSchedule(
                Instant.now().minus(1, ChronoUnit.HOURS),
                Instant.now().plus(1, ChronoUnit.HOURS),
                event.getVenue()
        );

        assertThatThrownBy(event::cancel)
                .isInstanceOf(IllegalStateException.class);
        assertThat(event.getStatus()).isEqualTo("CLOSED");
    }

    @Test
    void refuseDannulerUnBrouillon() {
        Event event = nouveauBrouillon();

        assertThatThrownBy(event::cancel)
                .isInstanceOf(IllegalStateException.class);

        assertThat(event.getStatus()).isEqualTo("DRAFT");
    }


    private Event nouveauBrouillon() {
        Instant debut = Instant.now().plus(7, ChronoUnit.DAYS);

        return new Event(
                "Concert Jazz",
                "Concert à Casablanca",
                new Category("Musique", "Concerts"),
                new Venue("Salle Atlas", "12 avenue des FAR", "Casablanca", 200),
                debut,
                debut.plus(2, ChronoUnit.HOURS),
                null,
                "organisateur-test"
        );
    }
}