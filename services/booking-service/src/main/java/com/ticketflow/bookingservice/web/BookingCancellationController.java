package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.service.BookingCancellationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

@RestController
public class BookingCancellationController {

    private final BookingCancellationService cancellation;
    private final BookingRepository repository;

    public BookingCancellationController(
            BookingCancellationService cancellation, BookingRepository repository
    ) {
        this.cancellation = cancellation;
        this.repository = repository;
    }

    @PostMapping("/api/v1/bookings/{id}/cancel")
    public ResponseEntity<?> cancel(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) CancelBookingRequest request,
            Principal principal
    ) {
        String path = "/api/v1/bookings/" + id + "/cancel";
        UUID customerId = BookingQueryController.customerIdFrom(principal);

        if (customerId == null) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                    "Authentification requise.", path);
        }

        String reason = request == null ? null : request.reason();
        if (reason != null && reason.length() > 255) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Le motif est limité à 255 caractères.", path);
        }

        boolean cancelled = cancellation.cancel(id, customerId, reason, Instant.now());
        var booking = repository.findByIdAndCustomerId(id, customerId);

        if (cancelled) {
            return ResponseEntity.ok(
                    BookingController.BookingResponse.from(booking.orElseThrow())
            );
        }

        if (booking.isPresent()) {
            return error(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION",
                    "Cette réservation ne peut pas être annulée dans son état actuel.", path);
        }

        if (repository.existsById(id)) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Cette réservation appartient à un autre client.", path);
        }

        return error(HttpStatus.NOT_FOUND, "BOOKING_NOT_FOUND",
                "Réservation introuvable.", path);
    }

    private static ResponseEntity<BookingController.ErrorResponse> error(
            HttpStatus status, String code, String message, String path
    ) {
        return ResponseEntity.status(status)
                .body(new BookingController.ErrorResponse(code, message, Instant.now(), path));
    }

    public record CancelBookingRequest(String reason) {}
}
