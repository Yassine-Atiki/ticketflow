package com.ticketflow.notificationservice.client;

import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Contract validated by the team lead:
 * GET /api/v1/internal/bookings/{bookingId}/notification-snapshot
 * secured with the notification-service-m2m OAuth2 client credentials,
 * realm role booking:notification:read and audience booking-api.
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
}
