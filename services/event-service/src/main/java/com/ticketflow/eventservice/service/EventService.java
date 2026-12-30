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
import com.ticketflow.eventservice.dto.PageManagedEvents;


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
import com.ticketflow.eventservice.dto.UpdateEventDraftRequest;
import org.springframework.beans.factory.annotation.Value;
@Service
public class EventService {

    private final EventRepository eventRepository;
    private final EntityManager entityManager;
    private final EventOutboxWriter outbox;
    private final EventAudit audit;
    @Value("${event.cancellation.enabled:false}")
    private boolean cancellationSagaEnabled;

    public EventService(
            EventRepository eventRepository,
            EntityManager entityManager,
            EventOutboxWriter outbox,
            EventAudit audit
    ) {
        this.eventRepository = eventRepository;
        this.entityManager = entityManager;
        this.outbox = outbox;
        this.audit = audit;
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
                            imageUrl, createdBy, 0L, null, null, null).getId();
    }


    private Event saveDraft(
            String title, String description, Long categoryId, Long venueId,
            Instant startDate, Instant endDate, String imageUrl, String createdBy,
            long totalTicketCapacity, String organizerDisplayName,
            String attendanceInstructions, String correlationId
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

        Venue venue = entityManager.find(Venue.class, venueId, LockModeType.PESSIMISTIC_WRITE);
        if (venue == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Lieu introuvable.");
        }

        Integer venueCapacity = venue.getCapacity();
        if (venueCapacity != null && totalTicketCapacity > venueCapacity) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "La capacité totale des billets dépasse la capacité du lieu."
            );
        }
        Event event = new Event(
                title, description, category, venue,
                startDate, endDate, imageUrl, createdBy
        );
        event.setPublicInfo(organizerDisplayName, attendanceInstructions);

        Event saved = eventRepository.save(event);
        audit.success("EVENT_CREATE", saved.getId(), createdBy, correlationId, null, EventAudit.eventState(saved));
        return saved;
    }

    @Transactional
    public UUID createDraft(CreateEventRequest request, String createdBy) {
        return createDraftResponse(request, createdBy).id();
    }

    @Transactional
    public EventResponse createDraftResponse(CreateEventRequest request, String createdBy) {
        String correlationId = EventAudit.correlationId(null);
        long totalTicketCapacity = request.tiers() == null
                ? 0L
                : request.tiers().stream()
                .mapToLong(CreateEventRequest.TicketTierRequest::totalCapacity)
                .sum();

        Event event = saveDraft(
                request.title(), request.description(), request.categoryId(), request.venueId(),
                request.startDate(), request.endDate(), request.imageUrl(), createdBy,
                totalTicketCapacity, request.organizerDisplayName(), request.attendanceInstructions(),
                correlationId
        );

        List<EventResponse.TicketTierResponse> tiers = new ArrayList<>();
        if (request.tiers() != null) {
            for (CreateEventRequest.TicketTierRequest input : request.tiers()) {
                TicketTier tier = new TicketTier(
                        event, input.name(), input.price(), input.currency(), input.totalCapacity()
                );
                entityManager.persist(tier);
                audit.success(
                        "TIER_CREATE", tier.getId(), createdBy, correlationId,
                        null, EventAudit.tierState(tier)
                );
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
                event.getImageUrl(), List.copyOf(tiers), event.getOrganizerDisplayName(), event.getAttendanceInstructions(), event.getArchivedAt()
        );
    }

    @Transactional
    public EventResponse publish(UUID eventId, String username, boolean admin) {
        return publish(eventId, username, admin, null);
    }

    @Transactional
    public EventResponse publish(UUID eventId, String username, boolean admin, String correlationId) {
        return changeStatus(eventId, username, admin, event -> {
            lockVenue(event.getVenue().getId());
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
        if (cancellationSagaEnabled) {
            return startCancellation(eventId, username, admin);
        }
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
    private EventResponse startCancellation(UUID eventId, String username, boolean admin) {
        String correlationId = EventAudit.correlationId(null);

        return changeStatus(eventId, username, admin, event -> {
            if ("CANCELLATION_PENDING".equals(event.getStatus())) {
                return;
            }

            Map<String, Object> before = EventAudit.eventState(event);
            event.requestCancellation();
            UUID cancellationId = UUID.randomUUID();

            entityManager.createNativeQuery("""
                    INSERT INTO event_cancellation_saga
                        (event_id, cancellation_id, correlation_id, started_at)
                    VALUES (:eventId, :cancellationId, :correlationId, CURRENT_TIMESTAMP)
                    """)
                    .setParameter("eventId", eventId)
                    .setParameter("cancellationId", cancellationId)
                    .setParameter("correlationId", correlationId)
                    .executeUpdate();

            outbox.appendCancellation(eventId, cancellationId, correlationId, false);
            audit.success(
                    "EVENT_CANCELLATION_REQUESTED",
                    eventId,
                    username,
                    correlationId,
                    before,
                    EventAudit.eventState(event)
            );
        }, null, correlationId);
    }
    @Transactional
    public void completeCancellation(UUID eventId, UUID cancellationId, String correlationId) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null) {
            throw new IllegalArgumentException("Événement d'annulation introuvable.");
        }

        var rows = entityManager.createNativeQuery("""
                SELECT CAST(cancellation_id AS varchar), correlation_id, completed_at
                FROM event_cancellation_saga
                WHERE event_id = :eventId
                """)
                .setParameter("eventId", eventId)
                .getResultList();

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Aucune Saga d'annulation pour cet événement.");
        }

        Object[] saga = (Object[]) rows.getFirst();
        UUID storedCancellationId = UUID.fromString((String) saga[0]);
        String storedCorrelationId = (String) saga[1];

        if (!storedCancellationId.equals(cancellationId)
                || !storedCorrelationId.equals(correlationId)) {
            throw new IllegalArgumentException(
                    "Le retour Booking ne correspond pas à la Saga d'annulation."
            );
        }
        if (saga[2] != null && "CANCELLED".equals(event.getStatus())) {
            return;
        }

        if (!"CANCELLATION_PENDING".equals(event.getStatus()) || saga[2] != null) {
            throw new IllegalStateException("État incohérent pour finaliser l'annulation.");
        }

        boolean hasActiveReservations = !entityManager.createQuery("""
                select reservation.bookingId
                from CapacityReservation reservation
                where reservation.eventId = :eventId
                  and reservation.released = false
                """, UUID.class)
                .setParameter("eventId", eventId)
                .setMaxResults(1)
                .getResultList()
                .isEmpty();

        if (hasActiveReservations) {
            throw new IllegalStateException(
                    "Des retenues sont encore actives. L'annulation reste en attente."
            );
        }

        Map<String, Object> before = EventAudit.eventState(event);
        event.finalizeCancellation();

        entityManager.createNativeQuery("""
                UPDATE event_cancellation_saga
                SET completed_at = CURRENT_TIMESTAMP
                WHERE event_id = :eventId
                """)
                .setParameter("eventId", eventId)
                .executeUpdate();

        outbox.appendCancellation(eventId, cancellationId, storedCorrelationId, true);
        audit.success(
                "EVENT_CANCELLED",
                eventId,
                "booking-service",
                storedCorrelationId,
                before,
                EventAudit.eventState(event)
        );
    }



    @Transactional
    public EventResponse archive(UUID eventId, String username, boolean admin, String correlationId) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        if (!admin && !event.getCreatedBy().equals(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        boolean closedAndEnded = "CLOSED".equals(event.getStatus()) && !event.getEndDate().isAfter(Instant.now());
        boolean sagaCompleted = "CANCELLED".equals(event.getStatus()) &&
                ((Number) entityManager.createNativeQuery("SELECT COUNT(*) FROM event_cancellation_saga WHERE event_id = :id AND completed_at IS NOT NULL")
                        .setParameter("id", eventId).getSingleResult()).longValue() == 1;
        boolean cancellationAudited = "CANCELLED".equals(event.getStatus())
                && !sagaCompleted && audit.hasCancellationCompletionEvidence(eventId);
        if (event.getArchivedAt() != null || (!closedAndEnded && !sagaCompleted && !cancellationAudited)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event cannot be archived");
        }
        Map<String, Object> before = EventAudit.eventState(event);
        event.archive();
        audit.success("EVENT_ARCHIVE", eventId, username, EventAudit.correlationId(correlationId), before, EventAudit.eventState(event));
        return toResponse(event, findTierResponses(eventId));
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

        Map<String, Object> before = EventAudit.eventState(event);
        try {
            transition.accept(event);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }

        String traceId = EventAudit.correlationId(correlationId);
        if (eventType != null) {
            outbox.append(eventId, eventType, event.getStatus(), traceId);
        }
        if (eventType != null || "CANCELLED".equals(event.getStatus())) {
            audit.success("EVENT_" + event.getStatus(), eventId, username, traceId, before, EventAudit.eventState(event));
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
            if (!"PUBLISHED".equals(event.getStatus()) && !"CLOSED".equals(event.getStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Seul un événement publié peut être modifié."
                );
            }

            if (!event.getStartDate().equals(request.startDate())
                    && !request.startDate().isAfter(Instant.now())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "La nouvelle date de début doit être dans le futur."
                );
            }

            if (!request.endDate().isAfter(request.startDate())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "La fin doit être postérieure au début."
                );
            }

            var oldVenue = event.getVenue();
            var lockedVenues = lockVenues(oldVenue.getId(), request.venueId());
            var venue = lockedVenues.get(request.venueId());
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
            if (!event.getStartDate().isAfter(Instant.now())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Planning already started.");
            }
            String traceId = EventAudit.correlationId(correlationId);

            Map<String, Object> before = EventAudit.eventState(event);
            event.updateSchedule(request.startDate(), request.endDate(), venue);
            outbox.appendUpdated(
                    eventId,
                    event.getEventVersion(),
                    event.getScheduleVersion(),
                    changes,
                    traceId
            );
            audit.success("EVENT_UPDATE", eventId, username, traceId, before, EventAudit.eventState(event));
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
                .filter(candidate -> "PUBLISHED".equals(candidate.getStatus()) && candidate.getArchivedAt() == null)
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
    public PageManagedEvents listManagedEvents(

            String actorId, boolean admin, int page, int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page invalide ou taille hors limites (1 à 100)."
            );

        }


        var pageable = PageRequest.of(
                page, size, Sort.by("startDate").ascending().and(Sort.by("id"))
        );

        var events = admin
                ? eventRepository.findAll(pageable)
                : eventRepository.findByCreatedBy(actorId, pageable);

        var items = events.map(event -> new PageManagedEvents.Item(
                event.getId(),
                event.getTitle(),
                event.getStatus(),
                event.getStartDate(),
                event.getEndDate()
        ));

        return new PageManagedEvents(
                items.getContent(),
                items.getNumber(),
                items.getSize(),
                items.getTotalElements(),
                items.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public EventResponse getManagedEvent(UUID eventId, String actorId, boolean admin) {
        Event event = eventRepository.findById(eventId)
                .filter(candidate -> admin || actorId.equals(candidate.getCreatedBy()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Événement introuvable."
                ));

        return toResponse(event, findTierResponses(eventId));
    }
    @Transactional
    public EventResponse updateManagedDraft(
            UUID eventId, UpdateEventDraftRequest request, String actorId, boolean admin
    ) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null || (!admin && !actorId.equals(event.getCreatedBy()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable.");
        }

        if ("PUBLISHED".equals(event.getStatus())) {
            if (!event.getCategory().getId().equals(request.categoryId()) || !java.util.Objects.equals(event.getOrganizerDisplayName(), request.organizerDisplayName())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Category and organizer cannot change after publication.");
            }
            String traceId = EventAudit.correlationId(null);
            if (!event.getStartDate().equals(request.startDate()) || !event.getEndDate().equals(request.endDate()) || !event.getVenue().getId().equals(request.venueId())) {
                updateSchedule(eventId, new UpdateEventScheduleRequest(request.startDate(), request.endDate(), request.venueId()), actorId, admin, traceId);
            }
            if (!java.util.Objects.equals(event.getTitle(), request.title()) || !java.util.Objects.equals(event.getDescription(), request.description()) || !java.util.Objects.equals(event.getImageUrl(), request.imageUrl()) || !java.util.Objects.equals(event.getAttendanceInstructions(), request.attendanceInstructions())) {
                Map<String, Object> before = EventAudit.eventState(event);
                event.updatePublishedContent(request.title(), request.description(), request.imageUrl(), request.attendanceInstructions());
                audit.success("EVENT_UPDATE", eventId, actorId, traceId, before, EventAudit.eventState(event));
            }
            return toResponse(event, findTierResponses(eventId));
        }

        if (!"DRAFT".equals(event.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Seul un brouillon peut être modifié."
            );
        }

        if (!request.startDate().isAfter(Instant.now())) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "La date de début doit être dans le futur."
            );
        }

        if (!request.endDate().isAfter(request.startDate())) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "La date de fin doit être après le début."
            );
        }

        Category category = entityManager.find(Category.class, request.categoryId());
        if (category == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Catégorie introuvable.");
        }

        Venue venue = lockVenues(event.getVenue().getId(), request.venueId())
                .get(request.venueId());

        var tiers = findTierResponses(eventId);
        long totalTicketCapacity = tiers.stream()
                .mapToLong(EventResponse.TicketTierResponse::totalCapacity)
                .sum();

        Integer venueCapacity = venue.getCapacity();
        if (venueCapacity != null && totalTicketCapacity > venueCapacity) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "La capacité totale des billets dépasse la capacité du lieu."
            );
        }

Map<String, Object> before = EventAudit.eventState(event);
        event.updateDraft(
                request.title(), request.description(), request.imageUrl(),
                category, venue, request.startDate(), request.endDate()
        );
event.setPublicInfo(request.organizerDisplayName(), request.attendanceInstructions());

        audit.success("EVENT_UPDATE", eventId, actorId, null, before, EventAudit.eventState(event));
        return toResponse(event, tiers);
    }

    private Venue lockVenue(Long venueId) {
        return lockVenues(venueId).get(venueId);
    }

    private Map<Long, Venue> lockVenues(Long... venueIds) {
        Map<Long, Venue> locked = new HashMap<>();
        java.util.Arrays.stream(venueIds)
                .distinct()
                .sorted()
                .forEach(id -> {
                    Venue venue = entityManager.find(
                            Venue.class, id, LockModeType.PESSIMISTIC_WRITE
                    );
                    if (venue == null) {
                        throw new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Lieu introuvable."
                        );
                    }
                    entityManager.refresh(venue, LockModeType.PESSIMISTIC_WRITE);
                    locked.put(id, venue);
                });
        return locked;
    }
    @Transactional
    public EventResponse.TicketTierResponse addDraftTier(
            UUID eventId,
            CreateEventRequest.TicketTierRequest request,
            String actorId,
            boolean admin
    ) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null || (!admin && !actorId.equals(event.getCreatedBy()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable.");
        }

        if (!"DRAFT".equals(event.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Seul un brouillon peut recevoir un nouveau tarif."
            );
        }

        Venue venue = event.getVenue();
        entityManager.refresh(venue, LockModeType.PESSIMISTIC_WRITE);

        long currentQuota = findTierResponses(eventId).stream()
                .mapToLong(EventResponse.TicketTierResponse::totalCapacity)
                .sum();
        long newQuota = currentQuota + request.totalCapacity();

        Integer venueCapacity = venue.getCapacity();
        if (venueCapacity != null && newQuota > venueCapacity) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "La capacité totale des billets dépasse la capacité du lieu."
            );
        }

        TicketTier tier = new TicketTier(
                event, request.name(), request.price(), request.currency(),
                request.totalCapacity()
        );
        entityManager.persist(tier);
        audit.success("TIER_CREATE", tier.getId(), actorId, null, null, EventAudit.tierState(tier));

        return new EventResponse.TicketTierResponse(
                tier.getId(), tier.getName(), tier.getPrice(), tier.getCurrency(),
                tier.getTotalCapacity(), tier.getAvailableCapacity()
        );
    }
    @Transactional
    public EventResponse.TicketTierResponse updateDraftTier(
            UUID eventId,
            UUID tierId,
            CreateEventRequest.TicketTierRequest request,
            String actorId,
            boolean admin
    ) {
        Event event = entityManager.find(Event.class, eventId, LockModeType.PESSIMISTIC_WRITE);
        if (event == null || (!admin && !actorId.equals(event.getCreatedBy()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable.");
        }

        TicketTier tier = entityManager.find(TicketTier.class, tierId);
        if (tier == null || !eventId.equals(tier.getEvent().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tarif introuvable.");
        }

        if ("DRAFT".equals(event.getStatus())) {
            if (tier.getAvailableCapacity() != tier.getTotalCapacity()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft tier has committed seats.");
            }
        } else if ("PUBLISHED".equals(event.getStatus())) {
            if (!tier.getName().equals(request.name()) || tier.getPrice().compareTo(request.price()) != 0
                    || !tier.getCurrency().equals(request.currency()) || request.totalCapacity() < tier.getTotalCapacity()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Only capacity increases are allowed.");
            }
        } else {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tier cannot be edited in this status.");
        }

        Venue venue = event.getVenue();
        entityManager.refresh(venue, LockModeType.PESSIMISTIC_WRITE);

        long otherTiersQuota = findTierResponses(eventId).stream()
                .filter(other -> !tierId.equals(other.id()))
                .mapToLong(EventResponse.TicketTierResponse::totalCapacity)
                .sum();

        Integer venueCapacity = venue.getCapacity();
        if (venueCapacity != null && otherTiersQuota + request.totalCapacity() > venueCapacity) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "La capacité totale des billets dépasse la capacité du lieu."
            );
        }

Map<String, Object> before = EventAudit.tierState(tier);
        if ("PUBLISHED".equals(event.getStatus())) {
            tier.increaseCapacity(request.totalCapacity());
        } else {
            tier.updateDraftDetails(request.name(), request.price(), request.currency(), request.totalCapacity());
        }
        audit.success("TIER_UPDATE", tierId, actorId, null, before, EventAudit.tierState(tier));

        return new EventResponse.TicketTierResponse(
                tier.getId(), tier.getName(), tier.getPrice(), tier.getCurrency(),
                tier.getTotalCapacity(), tier.getAvailableCapacity()
        );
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