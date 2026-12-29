package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.PageManagedEvents;
import com.ticketflow.eventservice.service.EventService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.ticketflow.eventservice.dto.EventResponse;
import org.springframework.web.bind.annotation.PathVariable;
import com.ticketflow.eventservice.dto.UpdateEventDraftRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizer/events")
public class OrganizerEventController {

    private final EventService eventService;

    public OrganizerEventController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping
    public PageManagedEvents listEvents(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            HttpServletRequest request
    ) {
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = request.isUserInRole("ADMIN");
        if (!admin && !request.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.listManagedEvents(principal.getName(), admin, page, size);
    }
    @GetMapping("/{id}")
    public EventResponse getEvent(
            @PathVariable("id") UUID id,
            HttpServletRequest request
    ) {
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = request.isUserInRole("ADMIN");
        if (!admin && !request.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.getManagedEvent(id, principal.getName(), admin);
    }
    @PutMapping("/{id}")
    public EventResponse updateDraft(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateEventDraftRequest body,
            HttpServletRequest request
    ) {
        var principal = request.getUserPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        boolean admin = request.isUserInRole("ADMIN");
        if (!admin && !request.isUserInRole("ORGANIZER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return eventService.updateManagedDraft(id, body, principal.getName(), admin);
    }
}