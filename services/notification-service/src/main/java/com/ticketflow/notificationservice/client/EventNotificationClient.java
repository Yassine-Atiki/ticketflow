package com.ticketflow.notificationservice.client;

import com.ticketflow.notificationservice.dto.EventNotificationSnapshotResponse;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Contract validated with the Event team:
 * GET /api/v1/internal/events/{eventId}/notification-snapshot
 * secured with the notification-service-m2m OAuth2 client credentials,
 * realm role event:notification:read and JWT audience event-service.
 */
@FeignClient(
        name = "event-service",
        contextId = "notificationEventClient",
        url = "${notification.event.base-url:http://localhost:8082}",
        configuration = EventFeignOAuth2Config.class
)
public interface EventNotificationClient {

    @GetMapping("/api/v1/internal/events/{eventId}/notification-snapshot")
    EventNotificationSnapshotResponse findNotificationSnapshot(
            @PathVariable("eventId") UUID eventId
    );
}
