package com.ticketflow.bookingservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "booking.event-cancellation.enabled",
        havingValue = "true"
)
public class EventCancellationWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(EventCancellationWorker.class);

    private final JdbcTemplate jdbc;
    private final EventCancellationService cancellationService;

    public EventCancellationWorker(
            JdbcTemplate jdbc,
            EventCancellationService cancellationService
    ) {
        this.jdbc = jdbc;
        this.cancellationService = cancellationService;
    }

    @Scheduled(
        fixedDelayString = "${booking.event-cancellation.delay:PT10S}"
    )
    public void processPendingCancellations() {

        var pending = jdbc.query("""
                SELECT cancellation_id, event_id
                FROM booking_event_cancellation
                WHERE status = 'PENDING'
                ORDER BY created_at, cancellation_id
                """,
                (row, index) -> new PendingCancellation(
                        row.getObject("cancellation_id", UUID.class),
                        row.getObject("event_id", UUID.class)
                )
        );

        for (var cancellation : pending) {
            try {
                processCancellation(cancellation);
            } catch (RuntimeException error) {
                LOGGER.warn(
                        "Event cancellation {} remains pending.",
                        cancellation.cancellationId(),
                        error
                );
            }
        }
    }

    private void processCancellation(
            PendingCancellation cancellation
    ) {
        UUID cancellationId = cancellation.cancellationId();
        UUID eventId = cancellation.eventId();

        cancellationService.preparePendingAttempts(
                cancellationId,
                eventId
        );

        var bookingIds = jdbc.query("""
                SELECT id
                FROM booking
                WHERE event_id = ?
                  AND status IN (
                      'PENDING_PAYMENT',
                      'CONFIRMED'
                  )
                ORDER BY id
                """,
                (row, index) -> row.getObject("id", UUID.class),
                eventId
        );

        for (UUID bookingId : bookingIds) {
            try {
                cancellationService.cancelBooking(
                        cancellationId,
                        eventId,
                        bookingId,
                        Instant.now()
                );
            } catch (RuntimeException error) {
                LOGGER.warn(
                        "Cancellation of booking {} remains pending.",
                        bookingId,
                        error
                );
            }
        }

        boolean completed = cancellationService.completeCancellation(
                cancellationId,
                eventId,
                Instant.now()
        );

        if (completed) {
            LOGGER.info(
                    "Event cancellation {} completed for event {}.",
                    cancellationId,
                    eventId
            );
        }
    }

    private record PendingCancellation(
            UUID cancellationId,
            UUID eventId
    ) {}
}