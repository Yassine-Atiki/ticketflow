package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies the version cursor used by EventUpdatedProcessor:
 * monotonic advance, replay suppression and rollback semantics.
 */
class EventChangeVersionRepositoryTest {

    private EmbeddedDatabase db;
    private JdbcTemplate jdbc;
    private EventChangeVersionRepository repository;
    private TransactionTemplate transaction;

    private final UUID eventId = UUID.randomUUID();
    private final Instant processedAt =
            Instant.parse("2027-02-01T10:30:00Z");

    @BeforeEach
    void setUp() {
        db = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("versions-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
                .addScript("db/migration/V6__create_event_change_notice.sql")
                .addScript("db/migration/V9__add_event_change_metadata.sql")
                .addScript("db/migration/V10__create_event_change_version.sql")
                .addScript("db/migration/V12__add_notification_schedule_version.sql")
                .build();

        jdbc = new JdbcTemplate(db);
        repository = new EventChangeVersionRepository(jdbc);
        transaction = new TransactionTemplate(
                new DataSourceTransactionManager(db)
        );
    }

    @AfterEach
    void close() {
        db.shutdown();
    }

    private boolean advance(long version) {
        return transaction.execute(status ->
                repository.advance(
                        eventId, version,
                        UUID.randomUUID(), processedAt
                )
        );
    }

    private Long lastVersion() {
        return repository.findLastVersion(eventId).orElse(null);
    }

    @Test
    void firstAdvanceCreatesTheCursor() {
        assertThat(advance(7L)).isTrue();
        assertThat(lastVersion()).isEqualTo(7L);
    }

    @Test
    void strictlyHigherVersionAdvancesTheCursor() {
        assertThat(advance(7L)).isTrue();
        assertThat(advance(9L)).isTrue();
        assertThat(lastVersion()).isEqualTo(9L);
    }

    @Test
    void replayOfTheSameVersionIsIgnored() {
        assertThat(advance(7L)).isTrue();
        assertThat(advance(7L)).isFalse();
        assertThat(lastVersion()).isEqualTo(7L);
    }

    @Test
    void lowerVersionNeverRollsTheCursorBack() {
        assertThat(advance(9L)).isTrue();
        assertThat(advance(4L)).isFalse();
        assertThat(lastVersion()).isEqualTo(9L);
    }

    @Test
    void negativeVersionIsRejectedBeforeAnyWrite() {
        assertThatThrownBy(() -> advance(-1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findLastVersion(eventId)).isEmpty();
    }

    @Test
    void rollbackLeavesTheCursorUntouchedSoAReplayCanResume() {
        assertThat(advance(7L)).isTrue();

        // Simulate a processing transaction that advances the cursor then fails
        // before committing its notices: the cursor must not move.
        UUID staleMessage = UUID.randomUUID();

        transaction.execute(status -> {
            Boolean moved = repository.advance(
                    eventId, 8L, staleMessage, processedAt
            );
            status.setRollbackOnly();
            return moved;
        });

        assertThat(lastVersion()).isEqualTo(7L);

        // The replayed message is accepted again after the rollback.
        assertThat(advance(8L)).isTrue();
        assertThat(lastVersion()).isEqualTo(8L);
    }

    @Test
    void advanceRequiresAnActiveTransaction() {
        // Propagation.MANDATORY only applies to the transaction-proxied bean,
        // so this check builds the repository through a minimal Spring context
        // instead of the raw instance used by the other tests.
        activeDataSource = db;

        try (var context =
                     new org.springframework.context.annotation
                             .AnnotationConfigApplicationContext(
                             ProxiedRepositoryConfig.class
                     )) {

            var proxied = context.getBean(
                    EventChangeVersionRepository.class
            );

            assertThatThrownBy(() ->
                    proxied.advance(
                            eventId, 7L,
                            UUID.randomUUID(), processedAt
                    )
            ).isInstanceOf(Exception.class);

            // The failed call must not have created or moved the cursor.
            assertThat(repository.findLastVersion(eventId))
                    .isEmpty();
        } finally {
            activeDataSource = null;
        }
    }

    private static volatile javax.sql.DataSource activeDataSource;

    @org.springframework.context.annotation.Configuration
    @org.springframework.transaction.annotation.EnableTransactionManagement
    static class ProxiedRepositoryConfig {

        @org.springframework.context.annotation.Bean
        javax.sql.DataSource versionTestDataSource() {
            return activeDataSource;
        }

        @org.springframework.context.annotation.Bean
        org.springframework.transaction.PlatformTransactionManager
        versionTestTransactionManager(javax.sql.DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @org.springframework.context.annotation.Bean
        JdbcTemplate versionTestJdbcTemplate(javax.sql.DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @org.springframework.context.annotation.Bean
        EventChangeVersionRepository versionTestRepository(JdbcTemplate jdbcTemplate) {
            return new EventChangeVersionRepository(jdbcTemplate);
        }
    }

    @Test
    void twoConcurrentAdvancesKeepOnlyTheHighestVersion() {
        // Serialized equivalents of two concurrent processors racing on the
        // same event row: the second writer loses the race and must observe
        // the strict monotonicity guard of the upsert.
        assertThat(advance(10L)).isTrue();
        assertThat(advance(11L)).isTrue();
        assertThat(advance(10L)).isFalse();

        assertThat(lastVersion()).isEqualTo(11L);

        var lastMessage = jdbc.queryForObject(
                "SELECT last_message_id FROM event_change_version WHERE event_id = ?",
                UUID.class, eventId
        );
        assertThat(lastMessage).isNotNull();
    }

    private boolean advanceSchedule(long version, long schedule) {
        return transaction.execute(status ->
                repository.advanceSchedule(
                        eventId,
                        version,
                        schedule,
                        UUID.randomUUID(),
                        processedAt
                )
        );
    }

    @Test
    void scheduleCursorIgnoresRepeatedAndOlderVersions() {
        assertThat(advanceSchedule(7L, 3L)).isTrue();
        assertThat(advanceSchedule(8L, 4L)).isTrue();

        assertThat(advanceSchedule(9L, 4L)).isFalse();
        assertThat(advanceSchedule(7L, 3L)).isFalse();

        assertThat(repository.findLastScheduleVersion(eventId))
                .contains(4L);
    }

    @Test
    void legacyCursorCanReceiveItsFirstScheduleVersion() {
        assertThat(advance(7L)).isTrue();

        assertThat(repository.findLastScheduleVersion(eventId))
                .isEmpty();

        assertThat(advanceSchedule(8L, 3L)).isTrue();

        assertThat(repository.findLastScheduleVersion(eventId))
                .contains(3L);

        assertThat(repository.findLastVersion(eventId))
                .contains(8L);
    }

    @Test
    void rolledBackScheduleCanBeProcessedAgain() {
        assertThat(advanceSchedule(7L, 3L)).isTrue();

        transaction.execute(status -> {
            assertThat(repository.advanceSchedule(
                    eventId, 8L, 4L,
                    UUID.randomUUID(), processedAt
            )).isTrue();

            status.setRollbackOnly();
            return null;
        });

        assertThat(repository.findLastScheduleVersion(eventId))
                .contains(3L);

        assertThat(advanceSchedule(8L, 4L)).isTrue();

        assertThat(repository.findLastScheduleVersion(eventId))
                .contains(4L);
    }

    @Test
    void rejectsNegativeScheduleVersion() {
        assertThatThrownBy(() -> advanceSchedule(7L, -1L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(repository.findLastScheduleVersion(eventId))
                .isEmpty();
    }

}
