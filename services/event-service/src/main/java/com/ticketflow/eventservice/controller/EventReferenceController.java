package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.Venue;
import jakarta.persistence.EntityManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ticketflow.eventservice.dto.CreateCategoryRequest;
import com.ticketflow.eventservice.persistence.CategoryRepository;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import com.ticketflow.eventservice.dto.CreateVenueRequest;
import com.ticketflow.eventservice.persistence.VenueRepository;
import com.ticketflow.eventservice.service.EventAudit;
import java.net.URI;
import jakarta.persistence.LockModeType;
import org.springframework.transaction.annotation.Transactional;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class EventReferenceController {
    private static final String CATEGORY_NAME_UNIQUE_CONSTRAINT = "category_name_key";

    private final EntityManager entityManager;
    private final CategoryRepository categoryRepository;
    private final VenueRepository venueRepository;
    private final EventAudit audit;

    public EventReferenceController(
            EntityManager entityManager,
            CategoryRepository categoryRepository,
            VenueRepository venueRepository,
            EventAudit audit
    ) {
        this.entityManager = entityManager;
        this.categoryRepository = categoryRepository;
        this.venueRepository = venueRepository;
        this.audit = audit;
    }

    @GetMapping("/categories")
    public List<CategorySummary> listCategories() {
        return entityManager.createQuery("""
                select category from Category category
                order by category.name, category.id
                """, Category.class)
                .getResultList()
                .stream()
                .map(category -> new CategorySummary(
                        category.getId(),
                        category.getName(),
                        category.getDescription()
                ))
                .toList();
    }
    @Transactional
    @PostMapping("/categories")
    public ResponseEntity<CategorySummary> createCategory(
            @Valid @RequestBody CreateCategoryRequest request,
            HttpServletRequest httpRequest
    ) {
        String actor = requireActor(httpRequest);
        String name = request.name().strip();
        if (categoryRepository.existsByName(name)) {
            throw categoryNameConflict(null);
        }
        Category category;

        try {
            category = categoryRepository.saveAndFlush(
                    new Category(name, request.description())
            );
        } catch (DataIntegrityViolationException error) {
            if (isCategoryNameUniqueViolation(error)) {
                throw categoryNameConflict(error);
            }
            throw error;
        }

        var response = new CategorySummary(
                category.getId(), category.getName(), category.getDescription()
        );
        audit.success(
                "CATEGORY_CREATE", category.getId().toString(), actor,
                httpRequest.getHeader("X-Correlation-Id"), null,
                state("name", category.getName(), "description", category.getDescription())
        );
        return ResponseEntity.created(URI.create("/api/v1/categories/" + category.getId()))
                .body(response);
    }
    @Transactional
    @PutMapping("/categories/{id}")
    public CategorySummary updateCategory(
            @PathVariable Long id,
            @Valid @RequestBody CreateCategoryRequest request,
            HttpServletRequest httpRequest
    ) {
        String actor = requireActor(httpRequest);
        String name = request.name().strip();
        Category current = categoryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Catégorie introuvable."
                ));
        Map<String, Object> before = state(
                "name", current.getName(), "description", current.getDescription()
        );
        if (categoryRepository.existsByNameAndIdNot(name, id)) {
            throw categoryNameConflict(null);
        }
        int updatedRows;

        try {
            updatedRows = categoryRepository.updateById(id, name, request.description());
        } catch (DataIntegrityViolationException error) {
            if (isCategoryNameUniqueViolation(error)) {
                throw categoryNameConflict(error);
            }
            throw error;
        }

        if (updatedRows == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Catégorie introuvable."
            );
        }

        audit.success(
                "CATEGORY_UPDATE", id.toString(), actor,
                httpRequest.getHeader("X-Correlation-Id"), before,
                state("name", name, "description", request.description())
        );
        return new CategorySummary(id, name, request.description());
    }

    private static ResponseStatusException categoryNameConflict(Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "Une catégorie porte déjà ce nom.", cause
        );
    }

    private static boolean isCategoryNameUniqueViolation(DataIntegrityViolationException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return CATEGORY_NAME_UNIQUE_CONSTRAINT.equals(violation.getConstraintName());
            }
        }
        return false;
    }

    @GetMapping("/venues")
    public List<VenueSummary> listVenues() {
        return entityManager.createQuery("""
                select venue from Venue venue
                order by venue.name, venue.id
                """, Venue.class)
                .getResultList()
                .stream()
                .map(venue -> new VenueSummary(
                        venue.getId(),
                        venue.getName(),
                        venue.getAddress(),
                        venue.getCity(),
                        venue.getCapacity()
                ))
                .toList();
    }
    @Transactional
    @PostMapping("/venues")
    public ResponseEntity<VenueSummary> createVenue(
            @Valid @RequestBody CreateVenueRequest request,
            HttpServletRequest httpRequest
    ) {
        String actor = requireActor(httpRequest);
        Venue venue = venueRepository.save(new Venue(
                request.name().strip(),
                request.address().strip(),
                request.city().strip(),
                request.capacity()
        ));

        var response = new VenueSummary(
                venue.getId(),
                venue.getName(),
                venue.getAddress(),
                venue.getCity(),
                venue.getCapacity()
        );
        audit.success(
                "VENUE_CREATE", venue.getId().toString(), actor,
                httpRequest.getHeader("X-Correlation-Id"), null,
                venueState(venue)
        );

        return ResponseEntity.created(URI.create("/api/v1/venues/" + venue.getId()))
                .body(response);
    }
    @Transactional
    @PutMapping("/venues/{id}")
    public VenueSummary updateVenue(
            @PathVariable Long id,
            @Valid @RequestBody CreateVenueRequest request,
            HttpServletRequest httpRequest
    ) {
        String actor = requireActor(httpRequest);
        Venue venue = entityManager.find(Venue.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (venue == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Lieu introuvable.");
        }

        Map<String, Object> before = venueState(venue);
        String name = request.name().strip();
        String address = request.address().strip();
        String city = request.city().strip();
        boolean locationChanged = !venue.getName().equals(name)
                || !venue.getAddress().equals(address)
                || !venue.getCity().equals(city);
        if (locationChanged) {
            long activeEvents = entityManager.createQuery("""
                    select count(event.id)
                    from Event event
                    where event.venue.id = :venueId
                      and (event.status = 'PUBLISHED'
                           or (event.status = 'CLOSED' and event.endDate > :now))
                    """, Long.class)
                    .setParameter("venueId", id)
                    .setParameter("now", Instant.now())
                    .getSingleResult();
            if (activeEvents > 0) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Le nom, l’adresse ou la ville d’un lieu utilisé par un événement actif ne peut pas être modifié."
                );
            }
        }

        Integer capacity = request.capacity();
        if (capacity != null) {
            boolean exceedsCapacity = !entityManager.createQuery("""
                    select tier.event.id
                    from TicketTier tier
                    where tier.event.venue.id = :venueId
                    group by tier.event.id
                    having sum(tier.totalCapacity) > :capacity
                    """, java.util.UUID.class)
                    .setParameter("venueId", id)
                    .setParameter("capacity", capacity.longValue())
                    .setMaxResults(1)
                    .getResultList()
                    .isEmpty();

            if (exceedsCapacity) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "La capacité du lieu est inférieure au quota de billets d'un événement associé."
                );
            }
        }

        venue.updateDetails(
                name,
                address,
                city,
                capacity
        );

        audit.success(
                "VENUE_UPDATE", id.toString(), actor,
                httpRequest.getHeader("X-Correlation-Id"), before, venueState(venue)
        );
        return new VenueSummary(
                venue.getId(),
                venue.getName(),
                venue.getAddress(),
                venue.getCity(),
                venue.getCapacity()
        );
    }


    public record CategorySummary(Long id, String name, String description) {}

    public record VenueSummary(
            Long id, String name, String address, String city, Integer capacity
    ) {}

    private static String requireActor(HttpServletRequest request) {
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return principal.getName();
    }

    private static Map<String, Object> venueState(Venue venue) {
        return state(
                "name", venue.getName(),
                "address", venue.getAddress(),
                "city", venue.getCity(),
                "capacity", venue.getCapacity()
        );
    }

    private static Map<String, Object> state(Object... fields) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            values.put((String) fields[i], fields[i + 1]);
        }
        return values;
    }
}
