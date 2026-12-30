package com.ticketflow.paymentservice.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PaymentProcessedEvents {

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public PaymentProcessedEvents(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.postgres = isPostgres(dataSource);
    }

    public boolean claim(UUID eventId, String eventType) {
        Timestamp processedAt = Timestamp.from(Instant.now());
        if (postgres) {
            int inserted = jdbc.update("""
                    INSERT INTO payment_processed_event (event_id, event_type, processed_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT (event_id) DO NOTHING
                    """, eventId, eventType, processedAt);
            return inserted == 1;
        }
        try {
            jdbc.update("""
                    INSERT INTO payment_processed_event (event_id, event_type, processed_at)
                    VALUES (?, ?, ?)
                    """, eventId, eventType, processedAt);
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    private static boolean isPostgres(DataSource dataSource) {
        try (var connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("postgresql");
        } catch (Exception ex) {
            return true;
        }
    }
}
