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