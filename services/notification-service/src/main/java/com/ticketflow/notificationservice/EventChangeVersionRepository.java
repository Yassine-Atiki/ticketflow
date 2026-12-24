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

        return jdbc.update("""
                INSERT INTO event_change_version (
                    event_id,
                    last_processed_version,
                    last_message_id,
                    updated_at
                )
                VALUES (?, ?, ?, ?)

                ON CONFLICT (event_id)
                DO UPDATE SET
                    last_processed_version =
                        EXCLUDED.last_processed_version,
                    last_message_id =
                        EXCLUDED.last_message_id,
                    updated_at =
                        EXCLUDED.updated_at

                WHERE event_change_version.last_processed_version
                    < EXCLUDED.last_processed_version
                """,
                eventId,
                eventVersion,
                messageId,
                processedAt.atOffset(ZoneOffset.UTC)
        ) == 1;
    }
}