package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class BookingIdempotency {

    private final BookingRepository repository;

    public BookingIdempotency(BookingRepository repository) {
        this.repository = repository;
    }

    public Optional<Booking> findReplay(
            UUID customerId, String idempotencyKey, CreateBookingRequest request
    ) {
        return repository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                .map(booking -> {
                    var savedLines = booking.getLines().stream()
                            .map(line -> new CreateBookingRequest.Line(
                                    line.getTicketTierId(), line.getQuantity()
                            ))
                            .toList();

                    boolean sameRequest = fingerprint(new CreateBookingRequest(booking.getEventId(), savedLines)).equals(fingerprint(request));

                    if (!sameRequest) {
                        throw new BookingCreationRules.Violation(
                                "IDEMPOTENCY_CONFLICT",
                                "Cette clé est déjà utilisée pour une autre demande."
                        );
                    }

                    return booking;
                });
    }
    static String fingerprint(CreateBookingRequest request) {
        var canonical = new StringBuilder(request.eventId().toString());

        request.lines().stream()
                .map(line -> line.ticketTierId() + ":" + line.quantity())
                .sorted()
                .forEach(line -> canonical.append('|').append(line));

        try {
            byte[] bytes = canonical.toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponible", exception);
        }
    }

}
