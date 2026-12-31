package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.service.BookingCreationRules;
import com.ticketflow.bookingservice.service.BookingCreationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class BookingController {

    private static final String PATH = "/api/v1/bookings";
    private final BookingCreationService creation;

    public BookingController(BookingCreationService creation) {
        this.creation = creation;
    }

    @PostMapping(PATH)
    public ResponseEntity<?> create(
            Principal principal,
            @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody CreateBookingRequest request
    ) {
        UUID customerId;
        try {
            if (principal == null || principal.getName() == null) {
                return unauthorized();
            }
            customerId = UUID.fromString(principal.getName());
            if (!customerId.toString().equalsIgnoreCase(principal.getName())) {
                return unauthorized();
            }
        } catch (IllegalArgumentException exception) {
            return unauthorized();
        }

        var result = creation.create(customerId, key, request);
        var body = BookingResponse.from(result.booking());
        return result.created()
                ? ResponseEntity.created(URI.create(PATH + "/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }

    @ExceptionHandler(BookingCreationRules.Violation.class)
    public ResponseEntity<ErrorResponse> businessError(BookingCreationRules.Violation error) {

        HttpStatus status = switch (error.code()) {

            case "VALIDATION_ERROR" ->
                    HttpStatus.BAD_REQUEST;

            case "EVENT_NOT_FOUND" ->
                    HttpStatus.NOT_FOUND;

            case "INSUFFICIENT_CAPACITY",
                 "IDEMPOTENCY_CONFLICT",
                 "RESERVATION_ALREADY_RELEASED" ->
                    HttpStatus.CONFLICT;

            case "EVENT_NOT_BOOKABLE",
                 "QUANTITY_LIMIT_EXCEEDED",
                 "CUSTOMER_NOT_FOUND",
                 "CUSTOMER_NOT_ELIGIBLE" ->
                    HttpStatus.UNPROCESSABLE_CONTENT;

            case "DEPENDENCY_UNAVAILABLE",
                 "CUSTOMER_AUTHENTICATION_FAILED" ->
                    HttpStatus.SERVICE_UNAVAILABLE;

            default ->
                    HttpStatus.INTERNAL_SERVER_ERROR;
        };

        String message = status == HttpStatus.INTERNAL_SERVER_ERROR
                ? "La réservation n’a pas pu être traitée." : error.getMessage();

        return error(status, error.code(), message, PATH);
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class,
            MissingRequestHeaderException.class
    })
    public ResponseEntity<ErrorResponse> invalidRequest(HttpServletRequest request) {
        return error(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                "Vérifie le corps de la demande et l’en-tête Idempotency-Key.",
                request.getRequestURI()
        );
    }

    private static ResponseEntity<ErrorResponse> unauthorized() {
        return error(
                HttpStatus.UNAUTHORIZED,
                "UNAUTHORIZED",
                "Authentification requise.",
                PATH
        );
    }

    private static ResponseEntity<ErrorResponse> error(
            HttpStatus status,
            String code,
            String message,
            String path
    ) {
        return ResponseEntity.status(status)
                .body(new ErrorResponse(code, message, Instant.now(), path));
    }

    public record ErrorResponse(
            String code,
            String message,
            Instant timestamp,
            String path
    ) {}

    public record BookingResponse(
            UUID id,
            UUID eventId,
            String status,
            List<LineResponse> lines,
            BigDecimal totalAmount,
            String currency,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        static BookingResponse from(Booking booking) {
            var lines = booking.getLines().stream()
                    .map(line -> new LineResponse(
                            line.getId(),
                            line.getTicketTierId(),
                            line.getQuantity(),
                            line.getUnitPriceSnapshot(),
                            line.getUnitPriceSnapshot().multiply(
                                    BigDecimal.valueOf(line.getQuantity())
                            )
                    ))
                    .toList();

            return new BookingResponse(
                    booking.getId(),
                    booking.getEventId(),
                    booking.getStatus(),
                    lines,
                    booking.getTotalAmount(),
                    booking.getCurrency(),
                    booking.getExpiresAt(),
                    booking.getCreatedAt(),
                    booking.getUpdatedAt()
            );
        }
    }

    public record LineResponse(
            UUID id,
            UUID ticketTierId,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {}
}