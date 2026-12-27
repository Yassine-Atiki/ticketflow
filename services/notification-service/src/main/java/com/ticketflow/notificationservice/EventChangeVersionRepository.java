package com.ticketflow.notificationservice;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class EventChangeVersionRepository {

    private final JdbcTemplate jdbc;

    public EventChangeVersionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> findLastVersion(UUID eventId) {

        return jdbc.query("""
                SELECT last_processed_version
                FROM event_change_version
                WHERE event_id = ?
                """,
                (row, index) ->
                    row.getLong("last_processed_version"),
                eventId
        ).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean advance(
            UUID eventId,
            long eventVersion,
            UUID messageId,
            Instant processedAt
    ) {

        if (eventVersion < 0) {
            throw new IllegalArgumentException(
                    "Invalid event version"
            );
        }

        var processedAtOffset =
                processedAt.atOffset(ZoneOffset.UTC);

        // Strictly increasing update first: the row lock taken by this
        // statement serialises concurrent advances on the same event, so a
        // later writer can never overwrite a newer processed version.
        if (jdbc.update("""
                UPDATE event_change_version
                SET last_processed_version = ?,
                    last_message_id = ?,
                    updated_at = ?
                WHERE event_id = ?
                  AND last_processed_version < ?
                """,
                eventVersion,
                messageId,
                processedAtOffset,
                eventId,
                eventVersion
        ) == 1) {
            return true;
        }

        // First processing of this event: insert the cursor. A concurrent
        // winner turns the insert into a no-op, and the strict update below
        // then settles the race in favour of the highest version.
        boolean inserted = jdbc.update("""
                INSERT INTO event_change_version (
                    event_id,
                    last_processed_version,
                    last_message_id,
                    updated_at
                )
                VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                eventId,
                eventVersion,
                messageId,
                processedAtOffset
        ) == 1;

        if (inserted) {
            return true;
        }

        // Lost insert race (or replay of an older message): only a strictly
        // higher version still moves the cursor.
        return jdbc.update("""
                UPDATE event_change_version
                SET last_processed_version = ?,
                    last_message_id = ?,
                    updated_at = ?
                WHERE event_id = ?
                  AND last_processed_version < ?
                """,
                eventVersion,
                messageId,
                processedAtOffset,
                eventId,
                eventVersion
        ) == 1;
    }

    public Optional<Long> findLastScheduleVersion(UUID eventId) {
        return jdbc.query("""
                SELECT last_processed_schedule_version
                FROM event_change_version
                WHERE event_id = ?
                  AND last_processed_schedule_version IS NOT NULL
                """,
                (row, index) ->
                        row.getLong("last_processed_schedule_version"),
                eventId
        ).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean advanceSchedule(
            UUID eventId,
            long eventVersion,
            long scheduleVersion,
            UUID messageId,
            Instant processedAt
    ) {
        if (eventVersion < 0 || scheduleVersion < 0) {
            throw new IllegalArgumentException("Invalid schedule version");
        }

        var timestamp = processedAt.atOffset(ZoneOffset.UTC);

        if (updateScheduleCursor(
                eventId, eventVersion, scheduleVersion,
                messageId, timestamp
        ) == 1) {
            return true;
        }

        boolean inserted = jdbc.update("""
                INSERT INTO event_change_version (
                    event_id,
                    last_processed_version,
                    last_processed_schedule_version,
                    last_message_id,
                    updated_at
                )
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                eventId,
                eventVersion,
                scheduleVersion,
                messageId,
                timestamp
        ) == 1;

        if (inserted) {
            return true;
        }

        return updateScheduleCursor(
                eventId, eventVersion, scheduleVersion,
                messageId, timestamp
        ) == 1;
    }

    private int updateScheduleCursor(
            UUID eventId,
            long eventVersion,
            long scheduleVersion,
            UUID messageId,
            java.time.OffsetDateTime timestamp
    ) {
        return jdbc.update("""
                UPDATE event_change_version
                SET last_processed_version =
                        GREATEST(last_processed_version, ?),
                    last_processed_schedule_version = ?,
                    last_message_id = ?,
                    updated_at = ?
                WHERE event_id = ?
                  AND (
                      last_processed_schedule_version IS NULL
                      OR last_processed_schedule_version < ?
                  )
                """,
                eventVersion,
                scheduleVersion,
                messageId,
                timestamp,
                eventId,
                scheduleVersion
        );
    }

}