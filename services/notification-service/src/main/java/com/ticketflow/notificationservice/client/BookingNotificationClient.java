package com.ticketflow.notificationservice.client;

import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Contracts validated by the team lead and exposed by Booking Service:
 * GET /api/v1/internal/bookings/{bookingId}/notification-snapshot
 * GET /api/v1/internal/events/{eventId}/bookings?status=CONFIRMED&page=0&size=50
 * GET /api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients?page=0&size=50
 * All three are secured with the notification-service-m2m OAuth2 client credentials,
 * realm role booking:notification:read and audience booking-service.
 * The bookings listing is a point-in-time read, never a durable snapshot.
 * The cancellation recipients listing is durable: it was built atomically before
 * any booking was compensated and is immutable once the cancellation is COMPLETED.
 */
@FeignClient(
        name = "booking-service",
        contextId = "notificationBookingClient",
        url = "${notification.booking.base-url:http://localhost:8083}",
        configuration = BookingFeignOAuth2Config.class
)
public interface BookingNotificationClient {

    @GetMapping("/api/v1/internal/bookings/{bookingId}/notification-snapshot")
    BookingNotificationSnapshotResponse findNotificationSnapshot(
            @PathVariable("bookingId") UUID bookingId
    );

    @GetMapping("/api/v1/internal/events/{eventId}/bookings")
    com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse listEventBookings(
            @PathVariable("eventId") UUID eventId,
            @RequestParam("status") String status,
            @RequestParam("page") int page,
            @RequestParam("size") int size
    );

    /**
     * Retrieves one page of the persistent recipients list for a completed cancellation.
     * Returns 404 if the (eventId, cancellationId) pair is unknown, 409 if the cancellation
     * is still PENDING, and 400 if pagination parameters are invalid (size > 50).
     */
    @GetMapping("/api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients")
    CancellationRecipientsPageResponse findCancellationRecipients(
            @PathVariable("eventId") UUID eventId,
            @PathVariable("cancellationId") UUID cancellationId,
            @RequestParam("page") int page,
            @RequestParam("size") int size
    );
}
