package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
public class InternalBookingController {

    private final BookingRepository repository;

    public InternalBookingController(BookingRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/api/v1/internal/bookings/{id}")
    public ResponseEntity<?> getBooking(@PathVariable("id") UUID id) {
        return repository.findById(id)
                .<ResponseEntity<?>>map(booking -> ResponseEntity.ok(new InternalBookingResponse(
                        booking.getId(),
                        booking.getCustomerId(),
                        booking.getStatus(),
                        booking.getTotalAmount(),
                        booking.getCurrency(),
                        booking.getExpiresAt()
                )))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(new BookingController.ErrorResponse(
                                "BOOKING_NOT_FOUND",
                                "Réservation introuvable.",
                                Instant.now(),
                                "/api/v1/internal/bookings/" + id
                        )));
    }

    public record InternalBookingResponse(
            UUID id,
            UUID customerId,
            String status,
            BigDecimal totalAmount,
            String currency,
            Instant expiresAt
    ) {}
}
