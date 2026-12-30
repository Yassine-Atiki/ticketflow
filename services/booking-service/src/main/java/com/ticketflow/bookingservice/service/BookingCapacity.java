package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.EventCapacityClient;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import feign.FeignException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Service
public class BookingCapacity {

    static final String ALREADY_RELEASED_CODE = "RESERVATION_ALREADY_RELEASED";

    private final EventCapacityClient client;
    private final ObjectMapper objectMapper;

    public BookingCapacity(EventCapacityClient client, ObjectMapper objectMapper) {
        this.client = client;
        this.objectMapper = objectMapper;
    }

    public void reserve(UUID bookingId, CreateBookingRequest request) {
        var lines = request.lines().stream()
                .map(line -> new EventCapacityClient.CapacityLine(
                        line.ticketTierId(), line.quantity()
                ))
                .toList();

        EventCapacityClient.CapacityResponse response;

        try {
            response = client.reserve(
                    request.eventId(),
                    new EventCapacityClient.CapacityRequest(bookingId, lines)
            );
        } catch (FeignException exception) {
            throw translateError(exception);
        }

        if (response == null
                || !bookingId.equals(response.bookingId())
                || !request.eventId().equals(response.eventId())
                || !"RESERVED".equals(response.status())) {
            throw new BookingCreationRules.Violation(
                    "DEPENDENCY_UNAVAILABLE",
                    "Event Service n’a pas confirmé la retenue des places."
            );
        }
    }

    private BookingCreationRules.Violation translateError(FeignException exception) {
        return switch (exception.status()) {
            case 404 -> new BookingCreationRules.Violation(
                    "EVENT_NOT_FOUND", "L’événement ou une catégorie est introuvable."
            );
            case 409 -> translateConflict(exception);
            case 422 -> new BookingCreationRules.Violation(
                    "EVENT_NOT_BOOKABLE", "Cet événement n’est plus ouvert à la réservation."
            );
            default -> new BookingCreationRules.Violation(
                    "DEPENDENCY_UNAVAILABLE",
                    "Event Service n’a pas pu confirmer la retenue des places."
            );
        };
    }

    private BookingCreationRules.Violation translateConflict(FeignException exception) {
        String code = conflictCode(exception);

        return switch (code) {
            case "INSUFFICIENT_CAPACITY" -> new BookingCreationRules.Violation(
                    code, "Il ne reste pas assez de places."
            );
            case "IDEMPOTENCY_CONFLICT" -> new BookingCreationRules.Violation(
                    code, "Cette référence de réservation est déjà utilisée."
            );
            case ALREADY_RELEASED_CODE -> new BookingCreationRules.Violation(
                    code,
                    "Cette tentative de réservation a déjà été libérée côté Event."
            );
            default -> unknownConflict();
        };
    }

    private BookingCreationRules.Violation unknownConflict() {
        return new BookingCreationRules.Violation(
                "DEPENDENCY_UNAVAILABLE",
                "Event Service a renvoyé un refus que Booking ne reconnaît pas."
        );
    }

    /**
     * Une libération est confirmée uniquement par le contrat convenu avec
     * Event : un HTTP 204 No Content sans corps, ou un HTTP 200 porteur
     * d’une confirmation RELEASED cohérente. Tout autre statut, y compris un
     * HTTP 404 ou un HTTP 409 quel que soit son code métier, laisse la
     * libération en attente : elle sera rejouée par BookingReleaseScheduler.
     * Le HTTP 409 RESERVATION_ALREADY_RELEASED n’est interprété que côté
     * retenue, où il constitue un refus définitif.
     */
    public void release(UUID eventId, UUID bookingId) {
        ResponseEntity<EventCapacityClient.CapacityResponse> response;

        try {
            response = client.release(eventId, bookingId);
        } catch (FeignException exception) {
            throw releaseUnconfirmed();
        }

        if (response == null) {
            throw releaseUnconfirmed();
        }

        if (response.getStatusCode().value() == 204) {
            return;
        }

        var body = response.getBody();

        if (body == null
                || !bookingId.equals(body.bookingId())
                || !eventId.equals(body.eventId())
                || !"RELEASED".equals(body.status())) {
            throw releaseUnconfirmed();
        }
    }

    private BookingCreationRules.Violation releaseUnconfirmed() {
        return new BookingCreationRules.Violation(
                "DEPENDENCY_UNAVAILABLE",
                "Event Service n’a pas confirmé la libération des places."
        );
    }

    private String conflictCode(FeignException exception) {
        try {
            return objectMapper.readTree(exception.contentUTF8())
                    .path("code").asString("");
        } catch (JacksonException invalidResponse) {
            return "";
        }
    }
}
