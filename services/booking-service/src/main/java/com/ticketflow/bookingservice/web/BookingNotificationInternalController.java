package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.dto.NotificationSnapshotResponse;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal endpoint consumed by Notification Service with the notification-service-m2m
 * OAuth2 client credentials (realm role booking:notification:read, audience booking-api).
 * Authorization is enforced by BookingSecurityConfig; this controller only reads data.
 */
@RestController
public class BookingNotificationInternalController {

    static final String PATH = "/api/v1/internal/bookings/{bookingId}/notification-snapshot";

    private final BookingRepository repository;

    public BookingNotificationInternalController(BookingRepository repository) {
        this.repository = repository;
    }

    @GetMapping(PATH)
    public ResponseEntity<?> notificationSnapshot(@PathVariable("bookingId") UUID bookingId) {
        return repository.findById(bookingId)
                .<ResponseEntity<?>>map(booking -> ResponseEntity.ok(
                        NotificationSnapshotResponse.from(booking)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                        new BookingController.ErrorResponse(
                                "BOOKING_NOT_FOUND",
                                "Réservation introuvable.",
                                Instant.now(),
                                "/api/v1/internal/bookings/" + bookingId + "/notification-snapshot"
                        )));
    }
}
