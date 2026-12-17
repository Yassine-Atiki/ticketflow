package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingAttemptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "booking.release-retry.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class BookingReleaseScheduler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(BookingReleaseScheduler.class);

    private final BookingAttemptRepository attempts;
    private final BookingCreationService creation;

    public BookingReleaseScheduler(
            BookingAttemptRepository attempts,
            BookingCreationService creation
    ) {
        this.attempts = attempts;
        this.creation = creation;
    }

    @Scheduled(fixedDelayString = "${booking.release-retry.delay:PT30S}")
    public void retryPendingReleases() {
        for (var bookingId : attempts.findAbandonedBookingIds()) {
            try {
                creation.recoverAbandonedAttempt(bookingId);
            } catch (RuntimeException error) {
                LOGGER.warn("Recovery of booking attempt {} failed.", bookingId, error);
            }
        }
        for (var bookingId : attempts.findPendingReleaseBookingIds()) {
            try {
                creation.retryPendingRelease(bookingId);
            } catch (RuntimeException error) {
                LOGGER.warn(
                        "La libération de la réservation {} reste en attente.",
                        bookingId,
                        error
                );
            }
        }
    }
}