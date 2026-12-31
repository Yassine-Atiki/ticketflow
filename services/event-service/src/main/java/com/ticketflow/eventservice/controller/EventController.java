package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CreateEventRequest;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.dto.PageEventSummary;
import com.ticketflow.eventservice.dto.UpdateEventScheduleRequest;
import com.ticketflow.eventservice.service.EventService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PutMapping;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventResponse createDraft(
            @Valid @RequestBody CreateEventRequest request,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        if (!httpRequest.isUserInRole("ORGANIZER")
                && !httpRequest.isUserInRole("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.createDraftResponse(request, principal.getName());
    }
    @PostMapping("/{id}/tiers")
    @ResponseStatus(HttpStatus.CREATED)
    public EventResponse.TicketTierResponse addDraftTier(
            @PathVariable("id") UUID id,
            @Valid @RequestBody CreateEventRequest.TicketTierRequest request,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.addDraftTier(id, request, principal.getName(), admin);
    }
    @PutMapping("/{id}/tiers/{tierId}")
    public EventResponse.TicketTierResponse updateDraftTier(
            @PathVariable("id") UUID id,
            @PathVariable("tierId") UUID tierId,
            @Valid @RequestBody CreateEventRequest.TicketTierRequest request,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.updateDraftTier(id, tierId, request, principal.getName(), admin);
    }


    @PatchMapping("/{id}/schedule")
    public EventResponse updateSchedule(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateEventScheduleRequest request,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.updateSchedule(
                id, request, principal.getName(), admin,
                httpRequest.getHeader("X-Correlation-Id")
        );
    }

    @PatchMapping("/{id}/publish")
    public EventResponse publish(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.publish(
                id, principal.getName(), admin, httpRequest.getHeader("X-Correlation-Id")
        );
    }

    @PatchMapping("/{id}/close")
    public EventResponse close(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.close(
                id, principal.getName(), admin, httpRequest.getHeader("X-Correlation-Id")
        );
    }

    @PatchMapping("/{id}/cancel")
    public EventResponse cancel(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.cancel(id, principal.getName(), admin);
    }

    @PatchMapping("/{id}/archive")
    public EventResponse archive(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        var principal = httpRequest.getUserPrincipal();

        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = httpRequest.isUserInRole("ADMIN");
        if (!admin && !httpRequest.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.archive(id, principal.getName(), admin, httpRequest.getHeader("X-Correlation-Id"));
    }

    @GetMapping
    public PageEventSummary searchPublished(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "categoryId", required = false) Long categoryId,
            @RequestParam(name = "venueId", required = false) Long venueId,
            @RequestParam(name = "city", required = false) String city,
            @RequestParam(name = "dateFrom", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(name = "dateTo", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(name = "minPrice", required = false) BigDecimal minPrice,
            @RequestParam(name = "maxPrice", required = false) BigDecimal maxPrice,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "sort", defaultValue = "startDate,asc") String sort
    ) {
        return eventService.searchPublished(
                q, categoryId, venueId, city, dateFrom, dateTo, minPrice, maxPrice, page, size, sort
        );
    }

    @GetMapping("/{id}")
    public EventResponse getPublishedEvent(@PathVariable("id") UUID id) {
        return eventService.getPublishedEvent(id);
    }
}