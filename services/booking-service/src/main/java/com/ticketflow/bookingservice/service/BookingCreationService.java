package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingAttemptRepository;
import org.springframework.beans.factory.annotation.Value;
import com.ticketflow.bookingservice.persistence.EventBookingGuard;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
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
    private final BookingCustomerEligibility customerEligibility;
    private final Duration holdDuration;
    private final TransactionTemplate transaction;

    private final EventBookingGuard eventGuard;


    public BookingCreationService(
            BookingAttemptRepository attempts,
            BookingRepository bookings,
            BookingIdempotency idempotency,
            BookingCreationRules rules,
            BookingEventCatalog catalog,
            BookingPricing pricing,
            BookingCapacity capacity,
            BookingCustomerEligibility customerEligibility,
            @Value("${booking.hold-duration:PT15M}") Duration holdDuration,
            PlatformTransactionManager transactionManager,
            EventBookingGuard eventGuard
    ) {
        this.attempts = attempts;
        this.bookings = bookings;
        this.idempotency = idempotency;
        this.rules = rules;
        this.catalog = catalog;
        this.pricing = pricing;
        this.capacity = capacity;
        this.customerEligibility = customerEligibility;
        this.holdDuration = holdDuration;
        this.eventGuard = eventGuard;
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

        rules.validate(request);
        var replay = idempotency.findReplay(customerId, key, request);
        if (replay.isPresent()) {
            return new Result(replay.get(), false);
        }

        // Vérifier l'éligibilité avant toute nouvelle tentative.
        String fingerprint = BookingIdempotency.fingerprint(request);

        validateExistingAttempt(customerId, key, fingerprint);

        try {
            customerEligibility.requireEligible(customerId);

        } catch (BookingCreationRules.Violation refusal) {

            // Une demande concurrente a pu terminer la réservation
            // pendant la vérification Customer.
            var completed = idempotency.findReplay(customerId, key, request);

            if (completed.isPresent()) {
                return new Result(completed.get(), false);
            }

            validateExistingAttempt(customerId, key, fingerprint);

            throw refusal;
        }

        // La tentative doit être enregistrée avant tout appel de retenue.
        BookingAttemptRepository.Attempt attempt;

        try {
            attempt = transaction.execute(status -> {
                requireEventOpen(request.eventId());
                return attempts.getOrCreate(
                        customerId, key, fingerprint, request.eventId()
                );
            });
        } catch (BookingCreationRules.Violation refusal) {
            var completed = idempotency.findReplay(
                    customerId, key, request
            );

            if (completed.isPresent()) {
                return new Result(completed.get(), false);
            }

            throw refusal;
        }

        if (!fingerprint.equals(attempt.requestFingerprint())) {
            throw new BookingCreationRules.Violation(
                    "IDEMPOTENCY_CONFLICT",
                    "Cette clé est déjà utilisée pour une autre demande."
            );
        }

        try {
            return transaction.execute(status -> {
                eventGuard.lock(request.eventId());

                var existingReplay = idempotency.findReplay(
                        customerId, key, request
                );

                if (existingReplay.isPresent()) {
                    return new Result(existingReplay.get(), false);
                }

                requireEventOpen(request.eventId());
                attempts.lock(attempt.bookingId());

                if (attempts.isReleaseRequested(attempt.bookingId())) {
                    throw new BookingCreationRules.Violation(
                            "IDEMPOTENCY_CONFLICT",
                            "Cette tentative est définitivement clôturée. "
                                    + "Utilise une nouvelle clé pour une nouvelle demande."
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
        } catch (BookingCreationRules.Violation refusal) {
            closeRefusedAttempt(attempt.bookingId(), request.eventId(), refusal);
            throw refusal;
        }
    }

    /**
     * Seul un refus HTTP 409 RESERVATION_ALREADY_RELEASED prouve, par
     * enregistrement durable côté Event, qu’aucune retenue ne peut exister
     * ni réapparaître pour ce bookingId : il autorise la clôture définitive
     * de la tentative, dans une transaction distincte de celle, annulée, qui
     * porte l’erreur métier.
     *
     * Les autres refus (INSUFFICIENT_CAPACITY, EVENT_NOT_BOOKABLE,
     * EVENT_NOT_FOUND) ne clôturent rien : une demande antérieure ayant subi
     * un timeout peut encore être en cours côté Event. La libération
     * compensatoire reste donc enregistrée et rejouée jusqu’à la
     * confirmation durable d’Event par HTTP 204. DEPENDENCY_UNAVAILABLE et
     * le refus de rejeu d’une clé connue (IDEMPOTENCY_CONFLICT) suivent la
     * même reprise.
     *
     * Concurrence : la création et la clôture se sérialisent sur le verrou
     * de ligne FOR UPDATE de booking_attempt. La clôture reverrouille la
     * tentative et revérifie l’absence de réservation avant de s’appliquer :
     * une réservation créée entre le rollback de la création et la clôture
     * n’est jamais clôturée à tort, et une tentative clôturée ne peut plus
     * servir à une nouvelle retenue.
     */

    private void validateExistingAttempt(
            UUID customerId,
            String key,
            String fingerprint
    ) {
        attempts.findState(customerId, key).ifPresent(state -> {

            if (!fingerprint.equals(state.requestFingerprint())) {

                throw new BookingCreationRules.Violation(
                        "IDEMPOTENCY_CONFLICT",
                        "Cette clé est déjà utilisée pour une autre demande."
                );
            }

            if (state.releaseRequested()) {

                throw new BookingCreationRules.Violation(
                        "IDEMPOTENCY_CONFLICT",
                        "Cette tentative est définitivement clôturée. "
                                + "Utilise une nouvelle clé."
                );
            }
        });
    }
    private void closeRefusedAttempt(UUID bookingId, UUID eventId, BookingCreationRules.Violation refusal) {
        if (!BookingCapacity.ALREADY_RELEASED_CODE.equals(refusal.code())) {
            return;
        }

        try {
            transaction.executeWithoutResult(status -> {
                attempts.lock(bookingId);

                if (bookings.existsById(bookingId)) {
                    return;
                }

                attempts.markDefinitivelyClosed(bookingId, eventId);
            });
        } catch (RuntimeException closureError) {
            refusal.addSuppressed(closureError);
        }
    }

    public void recoverAbandonedAttempt(UUID bookingId) {
        transaction.executeWithoutResult(status -> {
            attempts.lock(bookingId);
            attempts.markAbandonedRelease(bookingId);
        });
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

    private void requireEventOpen(UUID eventId) {
        eventGuard.lock(eventId);

        if (eventGuard.isCancellationRequested(eventId)) {
            throw new BookingCreationRules.Violation(
                    "EVENT_NOT_BOOKABLE",
                    "Cet événement fait l'objet d'une annulation."
            );
        }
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

    private static final class BookingWriteRejected extends RuntimeException {

        private final DataIntegrityViolationException error;

        private BookingWriteRejected(DataIntegrityViolationException error) {
            super(error);
            this.error = error;
        }
    }

    public record Result(Booking booking, boolean created) {}
}
