package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.dto.NotificationEventBookingsPage;
import com.ticketflow.bookingservice.dto.NotificationSnapshotResponse;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal endpoints consumed by Notification Service with the notification-service-m2m
 * OAuth2 client credentials (realm role booking:notification:read, audience booking-api).
 * Authorization is enforced by BookingSecurityConfig; these handlers only read data.
 * The paginated event listing is a point-in-time read, never a durable snapshot of the
 * affected bookings: durable retention of the bookings concerned by an event cancellation
 * must be coordinated before compensation runs, and a paginated read alone does not
 * guarantee that retention. Statuses may change as soon as compensation executes.
 */
@RestController
public class BookingNotificationInternalController {

    static final String SNAPSHOT_PATH = "/api/v1/internal/bookings/{bookingId}/notification-snapshot";
    static final String EVENT_BOOKINGS_PATH = "/api/v1/internal/events/{eventId}/bookings";
    /** Only the status validated with the team lead is accepted; nothing broader is exposed. */
    static final String NOTIFICATION_BOOKING_STATUS = "CONFIRMED";

    private final BookingRepository repository;

    public BookingNotificationInternalController(BookingRepository repository) {
        this.repository = repository;
    }

    @GetMapping(SNAPSHOT_PATH)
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

    @GetMapping(EVENT_BOOKINGS_PATH)
    @Transactional(readOnly = true)
    public ResponseEntity<?> eventBookings(
            @PathVariable("eventId") UUID eventId,
            @RequestParam("status") String status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "50") int size
    ) {
        String path = "/api/v1/internal/events/" + eventId + "/bookings";
        if (status == null || !NOTIFICATION_BOOKING_STATUS.equals(status)
                || page < 0 || size < 1 || size > 50) {
            return ResponseEntity.badRequest().body(
                    new BookingController.ErrorResponse(
                            "VALIDATION_ERROR",
                            "status doit être CONFIRMED, page positif ou nul, size entre 1 et 50.",
                            Instant.now(),
                            path
                    ));
        }
        var pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return ResponseEntity.ok(NotificationEventBookingsPage.from(
                repository.findAllByEventIdAndStatus(eventId, status, pageable)));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler({
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<BookingController.ErrorResponse> invalidSearchParameters(
            jakarta.servlet.http.HttpServletRequest request
    ) {
        return ResponseEntity.badRequest().body(
                new BookingController.ErrorResponse(
                        "VALIDATION_ERROR",
                        "status doit être CONFIRMED, page positif ou nul, size entre 1 et 50.",
                        Instant.now(),
                        request.getRequestURI()
                ));
    }
}
