package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
class ControlCodeIndexMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final ControlCodeCipher cipher;

    ControlCodeIndexMigration(JdbcTemplate jdbc, ControlCodeCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    @Override
    public void run(ApplicationArguments args) {
        while (true) {
            var batch = jdbc.query("""
                    SELECT id, control_code_encrypted FROM tickets
                    WHERE control_code_encrypted IS NOT NULL AND control_code_fingerprint IS NULL
                    ORDER BY id LIMIT 100
                    """, (row, index) -> new ExistingCode(row.getObject(1, UUID.class), row.getString(2)));
            if (batch.isEmpty()) {
                return;
            }
            for (ExistingCode ticket : batch) {
                jdbc.update("""
                        UPDATE tickets SET control_code_fingerprint = ?
                        WHERE id = ? AND control_code_fingerprint IS NULL
                        """, ControlCodeFingerprint.of(cipher.decrypt(ticket.encryptedCode())), ticket.id());
            }
        }
    }

    private record ExistingCode(UUID id, String encryptedCode) {
    }
}
