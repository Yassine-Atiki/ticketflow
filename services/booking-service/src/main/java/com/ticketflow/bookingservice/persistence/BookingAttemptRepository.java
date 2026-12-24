package com.ticketflow.bookingservice.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import java.util.List;

@Repository
public class BookingAttemptRepository {

    private final JdbcTemplate jdbc;

    public BookingAttemptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AttemptState> findState(
            UUID customerId,
            String idempotencyKey
    ) {
        return jdbc.query("""
            SELECT request_fingerprint,
                   release_event_id IS NOT NULL AS release_requested
            FROM booking_attempt
            WHERE customer_id = ?
              AND idempotency_key = ?
            """,
                (rs, rowNum) -> new AttemptState(
                        rs.getString("request_fingerprint"),
                        rs.getBoolean("release_requested")
                ),
                customerId,
                idempotencyKey
        ).stream().findFirst();
    }

    public record AttemptState(
            String requestFingerprint,
            boolean releaseRequested
    ) {}

    @Transactional
    public Attempt getOrCreate(
            UUID customerId, String idempotencyKey, String requestFingerprint
    ) {
        return getOrCreate(customerId, idempotencyKey, requestFingerprint, null);
    }

    @Transactional
    public Attempt getOrCreate(UUID customerId, String idempotencyKey,
                               String requestFingerprint, UUID eventId) {
        jdbc.update("""
                INSERT INTO booking_attempt
                    (customer_id, idempotency_key, booking_id, request_fingerprint, hold_event_id)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (customer_id, idempotency_key) DO NOTHING
                """, customerId, idempotencyKey, UUID.randomUUID(), requestFingerprint, eventId);

        if (eventId != null) {
            jdbc.update("""
                UPDATE booking_attempt SET hold_event_id = ?
                WHERE customer_id = ? AND idempotency_key = ?
                  AND request_fingerprint = ? AND hold_event_id IS NULL
                """, eventId, customerId, idempotencyKey, requestFingerprint);
        }

        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT booking_id, request_fingerprint
                FROM booking_attempt
                WHERE customer_id = ? AND idempotency_key = ?
                """, (result, rowNumber) -> new Attempt(
                result.getObject("booking_id", UUID.class),
                result.getString("request_fingerprint")
        ), customerId, idempotencyKey));
    }

    public record Attempt(UUID bookingId, String requestFingerprint) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID bookingId) {
        jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_attempt
                WHERE booking_id = ?
                FOR UPDATE
                """, UUID.class, bookingId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markReleasePending(UUID bookingId, UUID eventId) {
        jdbc.update("""
            UPDATE booking_attempt
            SET release_event_id = ?
            WHERE booking_id = ? AND release_event_id IS NULL
              AND NOT EXISTS (SELECT 1 FROM booking b WHERE b.id = booking_attempt.booking_id)
            """, eventId, bookingId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markReleased(UUID bookingId) {
        jdbc.update("""
            UPDATE booking_attempt
            SET released_at = CURRENT_TIMESTAMP
            WHERE booking_id = ? AND release_event_id IS NOT NULL
              AND released_at IS NULL
            """, bookingId);
    }

    public boolean isReleaseRequested(UUID bookingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT release_event_id IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> findPendingReleaseEventId(UUID bookingId) {
        return jdbc.query("""
            SELECT release_event_id
            FROM booking_attempt
            WHERE booking_id = ?
              AND release_event_id IS NOT NULL
              AND released_at IS NULL
            """, (result, rowNumber) -> result.getObject("release_event_id", UUID.class),
                bookingId
        ).stream().findFirst();
    }

    public List<UUID> findPendingReleaseBookingIds() {
        return jdbc.query("""
            SELECT booking_id
            FROM booking_attempt
            WHERE release_event_id IS NOT NULL
              AND released_at IS NULL
            ORDER BY created_at, booking_id
            """, (result, rowNumber) -> result.getObject("booking_id", UUID.class));
    }

    public List<UUID> findAbandonedBookingIds() {
        return jdbc.query("""
            SELECT a.booking_id FROM booking_attempt a
            WHERE a.hold_event_id IS NOT NULL AND a.release_event_id IS NULL
              AND a.created_at < CURRENT_TIMESTAMP - INTERVAL '1 minute'
              AND NOT EXISTS (SELECT 1 FROM booking b WHERE b.id = a.booking_id)
            ORDER BY a.created_at
            """, (rs, n) -> rs.getObject("booking_id", UUID.class));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markAbandonedRelease(UUID bookingId) {
        jdbc.update("""
            UPDATE booking_attempt a SET release_event_id = hold_event_id
            WHERE booking_id = ? AND hold_event_id IS NOT NULL
              AND release_event_id IS NULL
              AND created_at < CURRENT_TIMESTAMP - INTERVAL '1 minute'
              AND NOT EXISTS (SELECT 1 FROM booking b WHERE b.id = a.booking_id)
            """, bookingId);
    }

    /**
     * Clôture définitive d’une tentative dont Event a enregistré durablement
     * la libération (HTTP 409 RESERVATION_ALREADY_RELEASED sur une retenue).
     * Les colonnes release_event_id et released_at sont réutilisées : la
     * tentative n’apparaît plus ni dans les libérations en attente, ni dans
     * les tentatives abandonnées à récupérer, et toute nouvelle retenue avec
     * ce bookingId est refusée.
     *
     * La clause NOT EXISTS rejoue au niveau SQL le verrou applicatif : une
     * tentative dont la réservation existe déjà (création concurrente terminée
     * entre le rollback de la création et la clôture) n’est jamais clôturée,
     * ce qui éviterait de libérer une retenue vivante.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markDefinitivelyClosed(UUID bookingId, UUID eventId) {
        jdbc.update("""
            UPDATE booking_attempt
            SET release_event_id = ?, released_at = CURRENT_TIMESTAMP
            WHERE booking_id = ? AND released_at IS NULL
              AND NOT EXISTS (SELECT 1 FROM booking b WHERE b.id = booking_attempt.booking_id)
            """, eventId, bookingId);
    }
}
