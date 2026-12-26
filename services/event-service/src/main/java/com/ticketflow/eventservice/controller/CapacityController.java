package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CapacityRequest;
import com.ticketflow.eventservice.dto.CapacityResponse;
import com.ticketflow.eventservice.service.CapacityService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/events/{id}/capacity/reservations")
public class CapacityController {

    private final CapacityService capacityService;

    public CapacityController(CapacityService capacityService) {
        this.capacityService = capacityService;
    }

    @PostMapping
    public ResponseEntity<CapacityResponse> reserve(
            @PathVariable("id") UUID eventId,
            @Valid @RequestBody CapacityRequest request
    ) {
        var result = capacityService.reserve(eventId, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.response());
    }

    @DeleteMapping("/{bookingId}")
    public ResponseEntity<Void> release(
            @PathVariable("id") UUID eventId,
            @PathVariable("bookingId") UUID bookingId
    ) {
        capacityService.release(eventId, bookingId);
        return ResponseEntity.noContent().build();
    }
}
