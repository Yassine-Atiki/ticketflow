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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import com.ticketflow.eventservice.dto.CreateVenueRequest;
import com.ticketflow.eventservice.persistence.VenueRepository;
import java.net.URI;
import jakarta.persistence.LockModeType;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class EventReferenceController {

    private final EntityManager entityManager;
    private final CategoryRepository categoryRepository;
    private final VenueRepository venueRepository;

    public EventReferenceController(
            EntityManager entityManager,
            CategoryRepository categoryRepository,
            VenueRepository VenueRepository
    ) {
        this.entityManager = entityManager;
        this.categoryRepository = categoryRepository;
        this.venueRepository = VenueRepository;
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
    @PostMapping("/categories")
    public ResponseEntity<CategorySummary> createCategory(
            @Valid @RequestBody CreateCategoryRequest request
    ) {
        String name = request.name().strip();
        Category category;

        try {
            category = categoryRepository.saveAndFlush(
                    new Category(name, request.description())
            );
        } catch (DataIntegrityViolationException error) {
            if (categoryRepository.existsByName(name)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Une catégorie porte déjà ce nom.", error
                );
            }
            throw error;
        }

        var response = new CategorySummary(
                category.getId(), category.getName(), category.getDescription()
        );
        return ResponseEntity.created(URI.create("/api/v1/categories/" + category.getId()))
                .body(response);
    }
    @PutMapping("/categories/{id}")
    public CategorySummary updateCategory(
            @PathVariable Long id,
            @Valid @RequestBody CreateCategoryRequest request
    ) {
        String name = request.name().strip();
        int updatedRows;

        try {
            updatedRows = categoryRepository.updateById(id, name, request.description());
        } catch (DataIntegrityViolationException error) {
            if (categoryRepository.existsByNameAndIdNot(name, id)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Une catégorie porte déjà ce nom.", error
                );
            }
            throw error;
        }

        if (updatedRows == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Catégorie introuvable."
            );
        }

        return new CategorySummary(id, name, request.description());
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
    @PostMapping("/venues")
    public ResponseEntity<VenueSummary> createVenue(
            @Valid @RequestBody CreateVenueRequest request
    ) {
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

        return ResponseEntity.created(URI.create("/api/v1/venues/" + venue.getId()))
                .body(response);
    }
    @Transactional
    @PutMapping("/venues/{id}")
    public VenueSummary updateVenue(
            @PathVariable Long id,
            @Valid @RequestBody CreateVenueRequest request
    ) {
        Venue venue = entityManager.find(Venue.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (venue == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Lieu introuvable.");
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
                request.name().strip(),
                request.address().strip(),
                request.city().strip(),
                capacity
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
}
