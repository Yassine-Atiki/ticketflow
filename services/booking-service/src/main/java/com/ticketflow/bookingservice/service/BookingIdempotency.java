package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import org.springframework.stereotype.Service;

import java.util.Optional;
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

                    boolean sameRequest = booking.getEventId().equals(request.eventId())
                            && savedLines.size() == request.lines().size()
                            && savedLines.containsAll(request.lines());

                    if (!sameRequest) {
                        throw new BookingCreationRules.Violation(
                                "IDEMPOTENCY_CONFLICT",
                                "Cette clé est déjà utilisée pour une autre demande."
                        );
                    }

                    return booking;
                });
    }
}
