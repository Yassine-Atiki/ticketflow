package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.EventCancellationRepository;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EventCancellationInternalController {

    private final EventCancellationRepository repository;

    public EventCancellationInternalController(
            EventCancellationRepository repository
    ) {
        this.repository = repository;
    }

    @GetMapping(
        "/api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients"
    )
    @Transactional(readOnly = true)
    public ResponseEntity<?> recipients(
            @PathVariable("eventId") UUID eventId,
            @PathVariable("cancellationId") UUID cancellationId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "50") int size
    ) {
        String path = "/api/v1/internal/events/" + eventId
                + "/cancellations/" + cancellationId
                + "/recipients";

        if (page < 0 || size < 1 || size > 50) {
            return error(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR",
                    "Invalid pagination.",
                    path
            );
        }

        var status = repository.findStatus(
                eventId, cancellationId
        );

        if (status.isEmpty()) {
            return error(
                    HttpStatus.NOT_FOUND,
                    "CANCELLATION_NOT_FOUND",
                    "Cancellation not found.",
                    path
            );
        }

        if (!"COMPLETED".equals(status.get())) {
            return error(
                    HttpStatus.CONFLICT,
                    "CANCELLATION_PENDING",
                    "Cancellation is still being processed.",
                    path
            );
        }

        return ResponseEntity.ok(
                repository.recipients(
                        eventId, cancellationId, page, size
                )
        );
    }

    private ResponseEntity<?> error(
            HttpStatus status,
            String code,
            String message,
            String path
    ) {
        return ResponseEntity.status(status).body(
                new BookingController.ErrorResponse(
                        code, message, Instant.now(), path
                )
        );
    }
}