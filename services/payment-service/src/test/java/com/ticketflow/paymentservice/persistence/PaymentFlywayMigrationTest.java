package com.ticketflow.paymentservice.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.paymentservice.client.BookingClient;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
class PaymentFlywayMigrationTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        POSTGRES.start();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.h2.console.enabled", () -> "false");
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void cleanDatabaseAppliesEveryMigrationAndMatchesTheJpaModel() {
        List<String> versions = jdbc.query(
                "SELECT version FROM flyway_schema_history WHERE success = true AND version IS NOT NULL ORDER BY installed_rank",
                (row, index) -> row.getString("version"));
        assertThat(versions).containsExactly("1", "2", "3", "4", "5");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'payments'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                """
                SELECT is_nullable FROM information_schema.columns
                WHERE table_name = 'payment_outbox' AND column_name = 'payment_id'
                """,
                String.class)).isEqualTo("YES");
        assertThat(jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_name = 'payment_refund_requests' AND column_name = 'requested_payment_id'
                """,
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_name = 'payment_refund_requests' AND column_name = 'requested_payment_recorded'
                """,
                Integer.class)).isEqualTo(1);
    }

    @Test
    void upgradesAV1V2DatabaseWithoutLosingExistingPayments() throws Exception {
        String database = "payment_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection admin = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            admin.createStatement().execute("CREATE DATABASE " + database);
        }

        String upgradeUrl = POSTGRES.getJdbcUrl().replace(POSTGRES.getDatabaseName(), database);
        Flyway.configure()
                .dataSource(upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target("2")
                .load()
                .migrate();

        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
                upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.createStatement().execute("""
                    INSERT INTO payments (
                        id, customer_id, booking_id, active_booking_id, payer_name, amount, refunded_amount,
                        currency, status, provider, idempotency_key, correlation_id, created_at, updated_at)
                    VALUES (
                        '%s', '%s', '%s', '%s', 'sara', 20.00, 0.00,
                        'MAD', 'SUCCEEDED', 'SIMULATED', 'upgrade-key', '%s', NOW(), NOW())
                    """.formatted(paymentId, UUID.randomUUID(), bookingId, bookingId, UUID.randomUUID()));
        }

        Flyway.configure()
                .dataSource(upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(
                upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())) {
            var versions = connection.createStatement().executeQuery(
                    "SELECT version FROM flyway_schema_history WHERE success = true AND version IS NOT NULL ORDER BY installed_rank");
            assertThat(versions.next()).isTrue();
            assertThat(versions.getString(1)).isEqualTo("1");
            assertThat(versions.next()).isTrue();
            assertThat(versions.getString(1)).isEqualTo("2");
            assertThat(versions.next()).isTrue();
            assertThat(versions.getString(1)).isEqualTo("3");
            assertThat(versions.next()).isTrue();
            assertThat(versions.getString(1)).isEqualTo("4");
            assertThat(versions.next()).isTrue();
            assertThat(versions.getString(1)).isEqualTo("5");

            var payment = connection.createStatement().executeQuery(
                    "SELECT status FROM payments WHERE id = '" + paymentId + "'");
            assertThat(payment.next()).isTrue();
            assertThat(payment.getString(1)).isEqualTo("SUCCEEDED");

            var column = connection.createStatement().executeQuery("""
                    SELECT COUNT(*) FROM information_schema.columns
                    WHERE table_name = 'payment_refund_requests' AND column_name = 'requested_payment_id'
                    """);
            assertThat(column.next()).isTrue();
            assertThat(column.getInt(1)).isEqualTo(1);

            var recorded = connection.createStatement().executeQuery("""
                    SELECT COUNT(*) FROM information_schema.columns
                    WHERE table_name = 'payment_refund_requests' AND column_name = 'requested_payment_recorded'
                    """);
            assertThat(recorded.next()).isTrue();
            assertThat(recorded.getInt(1)).isEqualTo(1);
        }
    }
}
