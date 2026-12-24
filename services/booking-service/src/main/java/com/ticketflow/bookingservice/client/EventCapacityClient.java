package com.ticketflow.bookingservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.DeleteMapping;

import java.util.List;
import java.util.UUID;

@FeignClient(
        name = "event-service",
        contextId = "eventCapacityClient",
        configuration = EventFeignOAuth2Config.class
)
public interface EventCapacityClient {

    @PostMapping("/api/v1/internal/events/{id}/capacity/reservations")
    CapacityResponse reserve(
            @PathVariable("id") UUID eventId,
            @RequestBody CapacityRequest request
    );

    /**
     * ResponseEntity distingue une libération confirmée sans corps
     * (HTTP 204 No Content) d'une confirmation porteuse d'un corps
     * HTTP 200 RELEASED.
     */
    @DeleteMapping("/api/v1/internal/events/{id}/capacity/reservations/{bookingId}")
    ResponseEntity<CapacityResponse> release(
            @PathVariable("id") UUID eventId,
            @PathVariable("bookingId") UUID bookingId
    );


    record CapacityRequest(UUID bookingId, List<CapacityLine> lines) {}

    record CapacityLine(UUID ticketTierId, int quantity) {}

    record CapacityResponse(
            UUID bookingId,
            UUID eventId,
            String status,
            List<ReservedLine> lines
    ) {}

    record ReservedLine(UUID ticketTierId, int quantity, int availableCapacity) {}
}