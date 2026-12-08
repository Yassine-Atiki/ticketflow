package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingAttemptRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class BookingCreationService {

    private final BookingAttemptRepository attempts;
    private final BookingRepository bookings;
    private final BookingIdempotency idempotency;
    private final BookingCreationRules rules;
    private final BookingEventCatalog catalog;
    private final BookingPricing pricing;
    private final BookingCapacity capacity;
    private final Duration holdDuration;
    private final TransactionTemplate transaction;

    public BookingCreationService(
            BookingAttemptRepository attempts,
            BookingRepository bookings,
            BookingIdempotency idempotency,
            BookingCreationRules rules,
            BookingEventCatalog catalog,
            BookingPricing pricing,
            BookingCapacity capacity,
            @Value("${booking.hold-duration:PT15M}") Duration holdDuration,
            PlatformTransactionManager transactionManager
    ) {
        this.attempts = attempts;
        this.bookings = bookings;
        this.idempotency = idempotency;
        this.rules = rules;
        this.catalog = catalog;
        this.pricing = pricing;
        this.capacity = capacity;
        this.holdDuration = holdDuration;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Result create(UUID customerId, String key, CreateBookingRequest request) {
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new BookingCreationRules.Violation(
                    "VALIDATION_ERROR",
                    "Idempotency-Key doit contenir de 1 à 100 caractères."
            );
        }

        var replay = idempotency.findReplay(customerId, key, request);
        if (replay.isPresent()) {
            return new Result(replay.get(), false);
        }

        rules.validate(request);
        String fingerprint = fingerprint(request);

        // La tentative doit être enregistrée avant tout appel de retenue.
        var attempt = transaction.execute(
                status -> attempts.getOrCreate(customerId, key, fingerprint)
        );

        if (!fingerprint.equals(attempt.requestFingerprint())) {
            throw new BookingCreationRules.Violation(
                    "IDEMPOTENCY_CONFLICT",
                    "Cette clé est déjà utilisée pour une autre demande."
            );
        }

        try {
            return transaction.execute(status -> {
                attempts.lock(attempt.bookingId());

                if (attempts.isReleaseRequested(attempt.bookingId())) {
                    throw new BookingCreationRules.Violation(
                            "IDEMPOTENCY_CONFLICT",
                            "Cette tentative a été abandonnée. Utilise une nouvelle clé pour une nouvelle demande."
                    );
                }

                // Une autre demande a pu terminer pendant l’attente du verrou.
                return idempotency.findReplay(customerId, key, request)
                        .map(booking -> new Result(booking, false))
                        .orElseGet(() -> reserveAndSave(
                                attempt.bookingId(), customerId, key, request
                        ));
            });
        } catch (BookingWriteRejected rejected) {
            var originalError = rejected.error;
            UUID bookingId = attempt.bookingId();
            UUID eventId = request.eventId();

            try {
                // Première transaction : enregistrer la libération à faire.
                boolean releaseRequired = Boolean.TRUE.equals(transaction.execute(status -> {
                    attempts.lock(bookingId);

                    if (bookings.existsById(bookingId)) {
                        return false;
                    }

                    attempts.markReleasePending(bookingId, eventId);
                    return true;
                }));

                if (releaseRequired) {
                    retryPendingRelease(bookingId);
                }

            } catch (RuntimeException releaseError) {
                originalError.addSuppressed(releaseError);
            }

            throw originalError;
        }
    }

    public boolean retryPendingRelease(UUID bookingId) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            attempts.lock(bookingId);

            var eventId = attempts.findPendingReleaseEventId(bookingId);
            if (eventId.isEmpty()) {
                return false;
            }

            capacity.release(eventId.get(), bookingId);
            attempts.markReleased(bookingId);
            return true;
        }));
    }

    private Result reserveAndSave(
            UUID bookingId, UUID customerId, String key, CreateBookingRequest request
    ) {
        var quote = pricing.calculate(request, catalog.getPrices(request.eventId()));

        capacity.reserve(bookingId, request);

        Instant now = Instant.now();
        var booking = new Booking(
                bookingId, customerId, request.eventId(), key,
                quote, now, now.plus(holdDuration)
        );

        try {
            var saved = bookings.saveAndFlush(booking);
            bookings.enqueueBookingCreated(saved.getId(), UUID.randomUUID());
            return new Result(saved, true);
        } catch (DataIntegrityViolationException error) {
            throw new BookingWriteRejected(error);
        }
    }

    private static String fingerprint(CreateBookingRequest request) {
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

    private static final class BookingWriteRejected extends RuntimeException {

        private final DataIntegrityViolationException error;

        private BookingWriteRejected(DataIntegrityViolationException error) {
            super(error);
            this.error = error;
        }
    }

    public record Result(Booking booking, boolean created) {}
}
