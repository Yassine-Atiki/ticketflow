package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Set;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

@RestController
public class BookingQueryController {

    private final BookingRepository repository;

    public BookingQueryController(BookingRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/api/v1/bookings/{id}")
    public ResponseEntity<?> getBooking(@PathVariable("id") UUID id, Principal principal) {
        String path = "/api/v1/bookings/" + id;
        UUID customerId = customerIdFrom(principal);

        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new BookingController.ErrorResponse(
                            "UNAUTHORIZED", "Authentification requise.", Instant.now(), path
                    ));
        }

        var booking = repository.findByIdAndCustomerId(id, customerId);
        if (booking.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new BookingController.ErrorResponse(
                            "BOOKING_NOT_FOUND", "Réservation introuvable.", Instant.now(), path
                    ));
        }

        return ResponseEntity.ok(BookingController.BookingResponse.from(booking.get()));
    }

    private static final Set<String> BOOKING_STATUSES =
            Set.of("PENDING_PAYMENT", "CONFIRMED", "EXPIRED", "CANCELLED");

    @GetMapping("/api/v1/me/bookings")
    @Transactional(readOnly = true)
    public ResponseEntity<?> listMyBookings(
            Principal principal,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "status", required = false) String status
    ) {
        String path = "/api/v1/me/bookings";
        UUID customerId = customerIdFrom(principal);

        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new BookingController.ErrorResponse(
                            "UNAUTHORIZED", "Authentification requise.", Instant.now(), path
                    ));
        }

        if (page < 0 || size < 1 || size > 50
                || (status != null && !BOOKING_STATUSES.contains(status))) {
            return ResponseEntity.badRequest()
                    .body(new BookingController.ErrorResponse(
                            "VALIDATION_ERROR",
                            "page doit être positif ou nul, size entre 1 et 50, et status valide.",
                            Instant.now(), path
                    ));
        }

        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        var pageable = PageRequest.of(page, size, sort);

        var bookings = status == null
                ? repository.findAllByCustomerId(customerId, pageable)
                : repository.findAllByCustomerIdAndStatus(customerId, status, pageable);

        var content = bookings.getContent().stream()
                .map(BookingController.BookingResponse::from)
                .toList();

        return ResponseEntity.ok(new BookingPage(
                content, bookings.getNumber(), bookings.getSize(),
                bookings.getTotalElements(), bookings.getTotalPages()
        ));
    }

    public record BookingPage(
            List<BookingController.BookingResponse> content,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}


     static UUID customerIdFrom(Principal principal) {
        if (principal == null || principal.getName() == null) {
            return null;
        }

        try {
            UUID id = UUID.fromString(principal.getName());
            return id.toString().equalsIgnoreCase(principal.getName()) ? id : null;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }
}
