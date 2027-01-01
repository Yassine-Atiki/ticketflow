package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.CapacityRequest;
import com.ticketflow.eventservice.dto.CapacityResponse;
import com.ticketflow.eventservice.persistence.CapacityReservation;
import com.ticketflow.eventservice.persistence.Event;
import com.ticketflow.eventservice.persistence.TicketTier;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.time.Clock;
import java.util.UUID;

@Service
public class CapacityService {

    private final EntityManager entityManager;
    private final Clock clock;

    @Autowired
    public CapacityService(EntityManager entityManager) {
        this(entityManager, Clock.systemUTC());
    }

    CapacityService(EntityManager entityManager, Clock clock) {
        this.entityManager = entityManager;
        this.clock = clock;
    }

    void validateDistinctTiers(CapacityRequest request) {
        Set<UUID> tierIds = new HashSet<>();

        for (var line : request.lines()) {
            if (!tierIds.add(line.ticketTierId())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Chaque ticketTierId doit apparaître une seule fois."
                );
            }
        }
    }

    List<TicketTier> loadTiersForEvent(UUID eventId, CapacityRequest request) {
        validateDistinctTiers(request);

        List<TicketTier> tiers = new ArrayList<>();
        for (var line : request.lines()) {
            TicketTier tier = entityManager.find(TicketTier.class, line.ticketTierId());
            if (tier == null || !eventId.equals(tier.getEvent().getId())) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Tarif introuvable pour cet événement."
                );
            }

            tiers.add(tier);
        }

        return tiers;
    }

    private List<CapacityResponse.Line> reserveStock(Event event, CapacityRequest request) {
        if (event == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable.");
        }
        if (!"PUBLISHED".equals(event.getStatus()) || event.getArchivedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "EVENT_NOT_BOOKABLE"
            );
        }
        if (!event.getEndDate().isAfter(clock.instant())) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "EVENT_NOT_BOOKABLE"
            );
        }

        List<TicketTier> tiers = loadTiersForEvent(event.getId(), request);
        for (int i = 0; i < tiers.size(); i++) {
            if (request.lines().get(i).quantity() > tiers.get(i).getAvailableCapacity()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "INSUFFICIENT_CAPACITY");
            }
        }

        List<CapacityResponse.Line> lines = new ArrayList<>();
        for (int i = 0; i < tiers.size(); i++) {
            TicketTier tier = tiers.get(i);
            int quantity = request.lines().get(i).quantity();
            tier.reserve(quantity);
            lines.add(new CapacityResponse.Line(tier.getId(), quantity, tier.getAvailableCapacity()));
        }

        return lines;
    }

    @Transactional
    public ReservationResult reserve(UUID eventId, CapacityRequest request) {
        validateDistinctTiers(request);

        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        var existing = entityManager.find(CapacityReservation.class, request.bookingId());

        if (existing != null) {
            if (!eventId.equals(existing.getEventId())) {
                throw conflict();
            }

            if (existing.isReleased()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "RESERVATION_ALREADY_RELEASED"
                );
            }

            var snapshot = existing.response();
            Map<UUID, Integer> quantities = new HashMap<>();
            snapshot.lines().forEach(line -> quantities.put(line.ticketTierId(), line.quantity()));

            boolean sameLines = quantities.size() == request.lines().size()
                    && request.lines().stream().allMatch(line ->
                    line.quantity().equals(quantities.get(line.ticketTierId())));

            if (!sameLines) {
                throw conflict();
            }

            return new ReservationResult(snapshot, false);
        }

        var reservation = new CapacityReservation(
                request.bookingId(), eventId, reserveStock(event, request)
        );
        try {
            entityManager.persist(reservation);
            entityManager.flush();
        } catch (ConstraintViolationException error) {
            if ("23505".equals(error.getSQLState())) {
                throw conflict();
            }
            throw error;
        }

        return new ReservationResult(reservation.response(), true);
    }

    @Transactional
    public CapacityResponse release(UUID eventId, UUID bookingId) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable.");
        }

        var reservation = entityManager.find(CapacityReservation.class, bookingId);
        if (reservation == null) {
            reservation = CapacityReservation.releasedWithoutHold(bookingId, eventId);
            try {
                entityManager.persist(reservation);
                entityManager.flush();
            } catch (ConstraintViolationException error) {
                if ("23505".equals(error.getSQLState())) {
                    throw conflict();
                }
                throw error;
            }

            return reservation.response();
        }

        if (!eventId.equals(reservation.getEventId())) {
            throw conflict();
        }

        if (!reservation.isReleased()) {
            var lines = reservation.response().lines().stream()
                    .map(line -> new CapacityRequest.CapacityLine(line.ticketTierId(), line.quantity()))
                    .toList();

            reservation.release(loadTiersForEvent(eventId, new CapacityRequest(bookingId, lines)));
        }

        return reservation.response();
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT");
    }

    public record ReservationResult(CapacityResponse response, boolean created) {
    }
}