package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.CapacityRequest;
import com.ticketflow.eventservice.persistence.CapacityReservation;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Event;
import com.ticketflow.eventservice.persistence.TicketTier;
import com.ticketflow.eventservice.persistence.Venue;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "spring.config.location=classpath:/application-test.properties")
@ActiveProfiles("test")
@Transactional
class CapacityStockTest {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CapacityService capacityService;

    @Test
    void deduitLesPlacesDeToutesLesLignes() {
        var stock = createStock(5);

        capacityService.reserve(stock.eventId(), request(stock, 1));

        entityManager.flush();
        entityManager.clear();
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(3);
        assertThat(entityManager.find(TicketTier.class, stock.vipId()).getAvailableCapacity())
                .isZero();
    }

    @Test
    void conserveLesDeuxStocksSiUneLigneManqueDePlaces() {
        var stock = createStock(5);

        assertThatThrownBy(() -> capacityService.reserve(stock.eventId(), request(stock, 2)))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getReason()).isEqualTo("INSUFFICIENT_CAPACITY");
                });

        entityManager.flush();
        entityManager.clear();
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(5);
        assertThat(entityManager.find(TicketTier.class, stock.vipId()).getAvailableCapacity())
                .isEqualTo(1);
    }

    @Test
    void rejoueLaReservationEtLaLiberationSansModifierDeuxFoisLeStock() {
        var stock = createStock(5);
        var request = request(stock, 1);

        var initial = capacityService.reserve(stock.eventId(), request);
        entityManager.flush();
        entityManager.clear();

        var replay = capacityService.reserve(stock.eventId(),
                new CapacityRequest(request.bookingId(), request.lines().reversed()));

        assertThat(initial.created()).isTrue();
        assertThat(replay.created()).isFalse();
        assertThat(replay.response()).isEqualTo(initial.response());
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(3);

        var released = capacityService.release(stock.eventId(), request.bookingId());
        entityManager.flush();
        entityManager.clear();

        assertThat(capacityService.release(stock.eventId(), request.bookingId())).isEqualTo(released);
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(5);
        assertThat(entityManager.find(TicketTier.class, stock.vipId()).getAvailableCapacity())
                .isEqualTo(1);

        assertThatThrownBy(() -> capacityService.reserve(stock.eventId(), request))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getReason()).isEqualTo("RESERVATION_ALREADY_RELEASED");
                });
    }

    @Test
    void memoriseLaLiberationAvantLaRetenueEtConserveLeStock() {
        var stock = createStock(50);
        UUID bookingId = UUID.randomUUID();
        var request = new CapacityRequest(bookingId,
                List.of(new CapacityRequest.CapacityLine(stock.standardId(), 2)));

        assertThat(entityManager.find(CapacityReservation.class, bookingId)).isNull();
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(50);

        var released = capacityService.release(stock.eventId(), bookingId);
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.lines()).isEmpty();

        entityManager.flush();
        entityManager.clear();

        var stored = entityManager.find(CapacityReservation.class, bookingId);
        assertThat(stored).isNotNull();
        assertThat(stored.getEventId()).isEqualTo(stock.eventId());
        assertThat(stored.isReleased()).isTrue();
        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(50);

        assertThat(capacityService.release(stock.eventId(), bookingId)).isEqualTo(released);

        assertThatThrownBy(() -> capacityService.reserve(stock.eventId(), request))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getReason()).isEqualTo("RESERVATION_ALREADY_RELEASED");
                });

        entityManager.flush();
        entityManager.clear();

        assertThat(entityManager.find(TicketTier.class, stock.standardId()).getAvailableCapacity())
                .isEqualTo(50);
        assertThat(entityManager.find(CapacityReservation.class, bookingId).response())
                .isEqualTo(released);
    }

    private Stock createStock(int standardCapacity) {
        Category category = new Category("Musique", "Concerts");
        Venue venue = new Venue("Atlas", "Avenue des FAR", "Casablanca", 200);
        entityManager.persist(category);
        entityManager.persist(venue);

        Instant start = Instant.parse("2035-05-10T18:00:00Z");
        Event event = new Event("Concert Jazz", null, category, venue, start,
                start.plusSeconds(7200), null, "organisateur-test");
        event.publish();
        entityManager.persist(event);

        TicketTier standard = new TicketTier(
                event, "Standard", new BigDecimal("80"), "MAD", standardCapacity
        );
        TicketTier vip = new TicketTier(event, "VIP", new BigDecimal("120"), "MAD", 1);
        entityManager.persist(standard);
        entityManager.persist(vip);
        entityManager.flush();
        entityManager.clear();

        return new Stock(event.getId(), standard.getId(), vip.getId());
    }

    private CapacityRequest request(Stock stock, int vipQuantity) {
        return new CapacityRequest(UUID.randomUUID(), List.of(
                new CapacityRequest.CapacityLine(stock.standardId(), 2),
                new CapacityRequest.CapacityLine(stock.vipId(), vipQuantity)
        ));
    }

    private record Stock(UUID eventId, UUID standardId, UUID vipId) {
    }
}