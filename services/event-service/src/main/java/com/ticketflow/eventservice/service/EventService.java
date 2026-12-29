package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.dto.EventSummaryResponse;
import com.ticketflow.eventservice.dto.PageEventSummary;
import com.ticketflow.eventservice.messaging.EventOutboxWriter;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Event;
import com.ticketflow.eventservice.persistence.EventCatalogSpecification;
import com.ticketflow.eventservice.persistence.EventRepository;
import com.ticketflow.eventservice.persistence.TicketTier;
import com.ticketflow.eventservice.persistence.Venue;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import com.ticketflow.eventservice.dto.NotificationSnapshot;
import com.ticketflow.eventservice.dto.UpdateEventScheduleRequest;

@Service
public class EventService {

    private final EventRepository eventRepository;
    private final EntityManager entityManager;
    private final EventOutboxWriter outbox;

    public EventService(
            EventRepository eventRepository,
            EntityManager entityManager,
            EventOutboxWriter outbox
    ) {
        this.eventRepository = eventRepository;
        this.entityManager = entityManager;
        this.outbox = outbox;
    }

    @Transactional
    public UUID createDraft(
            String title,
            String description,
            Long categoryId,
            Long venueId,
            Instant startDate,
            Instant endDate,
            String imageUrl,
            String createdBy
    ) {
        return saveDraft(title, description, categoryId, venueId, startDate, endDate,
                imageUrl, createdBy).getId();
    }

    private Event saveDraft(
            String title, String description, Long categoryId, Long venueId,
            Instant startDate, Instant endDate, String imageUrl, String createdBy
    ) {
        if (title == null || title.isBlank() || title.length() > 255) {
            throw new IllegalArgumentException("Le titre doit contenir entre 1 et 255 caractères.");
        }

        if (startDate == null || !startDate.isAfter(Instant.now())) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "La date de début doit être dans le futur."
            );
        }

        if (endDate == null || !endDate.isAfter(startDate)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "La date de fin doit être après le début."
            );
        }

        if (categoryId == null || venueId == null) {
            throw new IllegalArgumentException("La catégorie et le lieu sont obligatoires.");
        }

        Category category = entityManager.find(Category.class, categoryId);
        if (category == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Catégorie introuvable.");
        }

        Venue venue = entityManager.find(Venue.class, venueId);
        if (venue == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Lieu introuvable.");
        }

        Event event = new Event(
                title, description, category, venue,
                startDate, endDate, imageUrl, createdBy
        );

        return eventRepository.save(event);
    }

    @Transactional
    public UUID createDraft(CreateEventRequest request, String createdBy) {
        return createDraftResponse(request, createdBy).id();
    }

    @Transactional
    public EventResponse createDraftResponse(CreateEventRequest request, String createdBy) {
        Event event = saveDraft(
                request.title(), request.description(), request.categoryId(), request.venueId(),
                request.startDate(), request.endDate(), request.imageUrl(), createdBy
        );

        List<EventResponse.TicketTierResponse> tiers = new ArrayList<>();
        if (request.tiers() != null) {
            for (CreateEventRequest.TicketTierRequest input : request.tiers()) {
                TicketTier tier = new TicketTier(
                        event, input.name(), input.price(), input.currency(), input.totalCapacity()
                );
                entityManager.persist(tier);
                tiers.add(new EventResponse.TicketTierResponse(
                        tier.getId(), tier.getName(), tier.getPrice(), tier.getCurrency(),
                        tier.getTotalCapacity(), tier.getAvailableCapacity()
                ));
            }
        }

        return toResponse(event, tiers);
    }

    private EventResponse toResponse(
            Event event,
            List<EventResponse.TicketTierResponse> tiers
    ) {
        Category category = event.getCategory();
        Venue venue = event.getVenue();

        return new EventResponse(
                event.getId(), event.getTitle(), event.getDescription(),
                new EventResponse.CategoryResponse(
                        category.getId(), category.getName(), category.getDescription()
                ),
                new EventResponse.VenueResponse(
                        venue.getId(), venue.getName(), venue.getAddress(),
                        venue.getCity(), venue.getCapacity()
                ),
                event.getStartDate(), event.getEndDate(), event.getStatus(),
                event.getImageUrl(), List.copyOf(tiers)
        );
    }

    @Transactional
    public EventResponse publish(UUID eventId, String username, boolean admin) {
        return publish(eventId, username, admin, null);
    }

    @Transactional
    public EventResponse publish(UUID eventId, String username, boolean admin, String correlationId) {
        return changeStatus(eventId, username, admin, event -> {
            if ("DRAFT".equals(event.getStatus()) && findTierResponses(eventId).isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "Ajoutez au moins un tarif avant la publication."
                );
            }
            event.publish();
        }, "EventPublished", correlationId);
    }

    @Transactional
    public EventResponse close(UUID eventId, String username, boolean admin) {
        return close(eventId, username, admin, null);
    }

    @Transactional
    public EventResponse close(UUID eventId, String username, boolean admin, String correlationId) {
        return changeStatus(eventId, username, admin, Event::close, "EventClosed", correlationId);
    }

    @Transactional
    public EventResponse cancel(UUID eventId, String username, boolean admin) {
        return changeStatus(eventId, username, admin, event -> {
            boolean hasActiveReservations = !entityManager.createQuery("""
                    select reservation.bookingId
                    from CapacityReservation reservation
                    where reservation.eventId = :eventId
                      and reservation.released = false
                    """, UUID.class)
                    .setParameter("eventId", event.getId())
                    .setMaxResults(1)
                    .getResultList()
                    .isEmpty();

            if (hasActiveReservations) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Impossible d’annuler un événement avec des réservations non libérées."
                );
            }

            event.cancel();
        }, null, null);
    }

    private EventResponse changeStatus(
            UUID eventId,
            String username,
            boolean admin,
            Consumer<Event> transition,
            String eventType,
            String correlationId
    ) {
        Event event = entityManager.find(
                Event.class, eventId, LockModeType.PESSIMISTIC_WRITE
        );

        if (event == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Événement introuvable."
            );
        }

        if (!admin && !event.getCreatedBy().equals(username)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Tu ne peux pas modifier le statut de cet événement."
            );
        }

        try {
            transition.accept(event);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }

        if (eventType != null) {
            outbox.append(eventId, eventType, event.getStatus(), correlationId);
        }

        return toResponse(event, findTierResponses(eventId));
    }

    @Transactional
    public EventResponse updateSchedule(
            UUID eventId,
            UpdateEventScheduleRequest request,
            String username,
            boolean admin,
            String correlationId
    ) {
        return changeStatus(eventId, username, admin, event -> {
            if (!"PUBLISHED".equals(event.getStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Seul un événement publié peut être modifié."
                );
            }

            if (!event.getStartDate().equals(request.startDate())
                    && !request.startDate().isAfter(Instant.now())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "La nouvelle date de début doit être dans le futur."
                );
            }

            if (!request.endDate().isAfter(request.startDate())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "La fin doit être postérieure au début."
                );
            }

            var oldVenue = event.getVenue();
            var venue = entityManager.find(Venue.class, request.venueId());
            if (venue == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Lieu introuvable.");
            }

            Map<String, Object> changes = new LinkedHashMap<>();

            if (!event.getStartDate().equals(request.startDate())) {
                changes.put("startDate", Map.of(
                        "oldValue", event.getStartDate().toString(),
                        "newValue", request.startDate().toString()
                ));
            }
            if (!event.getEndDate().equals(request.endDate())) {
                changes.put("endDate", Map.of(
                        "oldValue", event.getEndDate().toString(),
                        "newValue", request.endDate().toString()
                ));
            }
            if (!oldVenue.getId().equals(venue.getId())) {
                Integer venueCapacity = venue.getCapacity();
                long totalTierCapacity = findTierResponses(eventId).stream()
                        .mapToLong(EventResponse.TicketTierResponse::totalCapacity)
                        .sum();

                if (venueCapacity != null && totalTierCapacity > venueCapacity) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "La capacité du nouveau lieu est inférieure au nombre total de places proposées."
                    );
                }

                changes.put("venue", Map.of(
                        "oldValue", Map.of("id", oldVenue.getId(), "name", oldVenue.getName()),
                        "newValue", Map.of("id", venue.getId(), "name", venue.getName())
                ));
            }

            if (changes.isEmpty()) {
                return;
            }

            event.updateSchedule(request.startDate(), request.endDate(), venue);
            outbox.appendUpdated(
                    eventId,
                    event.getEventVersion(),
                    event.getScheduleVersion(),
                    changes,
                    correlationId
            );
        }, null, null);
    }

    @Transactional(readOnly = true)
    public NotificationSnapshot getNotificationSnapshot(UUID eventId) {
        var event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Événement introuvable."
                ));

        var venue = event.getVenue();

        return new NotificationSnapshot(
                event.getId(),
                event.getStatus(),
                event.getStartDate(),
                event.getEndDate(),
                venue.getId(),
                venue.getName(),
                event.getEventVersion(),
                event.getScheduleVersion()
        );
    }

    @Transactional(readOnly = true)
    public EventResponse getPublishedEvent(UUID eventId) {
        Event event = eventRepository.findById(eventId)
                .filter(candidate -> "PUBLISHED".equals(candidate.getStatus()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Événement publié introuvable."
                ));

        return toResponse(event, findTierResponses(eventId));
    }

    private List<EventResponse.TicketTierResponse> findTierResponses(UUID eventId) {
        return entityManager.createQuery("""
                select tier from TicketTier tier
                where tier.event.id = :eventId
                order by tier.id
                """, TicketTier.class)
                .setParameter("eventId", eventId)
                .getResultList()
                .stream()
                .map(tier -> new EventResponse.TicketTierResponse(
                        tier.getId(), tier.getName(), tier.getPrice(),
                        tier.getCurrency(), tier.getTotalCapacity(),
                        tier.getAvailableCapacity()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public PageEventSummary searchPublished(
            String q, Long categoryId, String city,
            LocalDate dateFrom, LocalDate dateTo,
            BigDecimal minPrice, BigDecimal maxPrice,
            int page, int size, String sort
    ) {
        if (page < 0 || size < 1
                || (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Pagination ou période invalide."
            );
        }

        if ((minPrice != null && minPrice.signum() < 0)
                || (maxPrice != null && maxPrice.signum() < 0)
                || (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bornes de prix invalides.");
        }

        ZoneId zone = ZoneId.of("Africa/Casablanca");
        Instant startFrom = dateFrom == null
                ? null : dateFrom.atStartOfDay(zone).toInstant();
        Instant startBefore = dateTo == null
                ? null : dateTo.plusDays(1).atStartOfDay(zone).toInstant();

        var specification = EventCatalogSpecification.publishedMatching(
                q, categoryId, city, startFrom, startBefore
        );
        if (minPrice != null || maxPrice != null) {
            specification = specification.and(
                    EventCatalogSpecification.minimumPriceBetween(minPrice, maxPrice)
            );
        }

        var events = eventRepository.findAll(
                specification, PageRequest.of(page, size, catalogSort(sort))
        );
        var ids = events.getContent().stream().map(Event::getId).toList();
        var pricesAndStock = findPricesAndStock(ids);

        var summaries = events.map(event -> {
            Category category = event.getCategory();
            CatalogStock stock = pricesAndStock.get(event.getId());

            return new EventSummaryResponse(
                    event.getId(), event.getTitle(), event.getVenue().getCity(),
                    event.getStartDate(), stock == null ? null : stock.minimumPrice(),
                    event.getStatus(),
                    new EventResponse.CategoryResponse(
                            category.getId(), category.getName(), category.getDescription()
                    ),
                    stock != null && stock.available() > 0 ? "AVAILABLE" : "SOLD_OUT"
            );
        });

        return new PageEventSummary(
                summaries.getContent(), summaries.getNumber(), summaries.getSize(),
                summaries.getTotalElements(), summaries.getTotalPages()
        );
    }

    private Sort catalogSort(String sort) {
        Sort.Direction direction = switch (sort) {
            case "startDate,asc" -> Sort.Direction.ASC;
            case "startDate,desc" -> Sort.Direction.DESC;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Utilise startDate,asc ou startDate,desc pour le tri."
            );
        };

        return Sort.by(direction, "startDate").and(Sort.by("id"));
    }

    private Map<UUID, CatalogStock> findPricesAndStock(List<UUID> eventIds) {
        Map<UUID, CatalogStock> prices = new HashMap<>();
        if (eventIds.isEmpty()) {
            return prices;
        }

        var rows = entityManager.createQuery("""
                select tier.event.id as eventId, min(tier.price) as minimumPrice,
                       sum(tier.availableCapacity) as available
                from TicketTier tier
                where tier.event.id in :eventIds
                group by tier.event.id
                """, Tuple.class)
                .setParameter("eventIds", eventIds)
                .getResultList();

        for (Tuple row : rows) {
            prices.put(
                    row.get("eventId", UUID.class),
                    new CatalogStock(
                            row.get("minimumPrice", BigDecimal.class),
                            row.get("available", Long.class)
                    )
            );
        }

        return prices;
    }

    private record CatalogStock(BigDecimal minimumPrice, long available) {
    }
}