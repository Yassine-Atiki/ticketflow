package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@ConditionalOnProperty(
        name = "booking.expiration.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class BookingExpirationScheduler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(BookingExpirationScheduler.class);

    private final BookingRepository bookings;
    private final BookingExpirationService expiration;

    public BookingExpirationScheduler(
            BookingRepository bookings, BookingExpirationService expiration
    ) {
        this.bookings = bookings;
        this.expiration = expiration;
    }

    @Scheduled(fixedDelayString = "${booking.expiration.delay:PT30S}")
    public void runScheduledCycle() {
        runCycle(Instant.now());
    }

    public void runCycle(Instant cutoff) {
        var candidates = bookings.findAllByStatusAndExpiresAtLessThanEqual(
                "PENDING_PAYMENT",
                cutoff,
                PageRequest.of(0, 50, Sort.by("expiresAt", "id"))
        );

        for (var booking : candidates) {
            try {
                expiration.expire(booking.getId(), cutoff);
            } catch (RuntimeException error) {
                LOGGER.warn("Échec de l’expiration de la réservation {}.",
                        booking.getId(), error);
            }
        }

        for (var bookingId : expiration.findPendingReleaseIds()) {
            try {
                expiration.releaseExpiredBooking(bookingId);
            } catch (RuntimeException error) {
                LOGGER.warn("La libération de la réservation {} reste en attente.",
                        bookingId, error);
            }
        }
    }
}
