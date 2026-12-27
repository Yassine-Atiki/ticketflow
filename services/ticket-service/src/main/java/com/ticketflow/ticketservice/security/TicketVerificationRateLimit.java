package com.ticketflow.ticketservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class TicketVerificationRateLimit {
    private final JdbcTemplate jdbc;
    private final int maxAttempts;

    public TicketVerificationRateLimit(JdbcTemplate jdbc,
            @Value("${ticket.verification.max-attempts-per-minute:60}") int maxAttempts) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("La limite de vérification doit être positive");
        }
        this.jdbc = jdbc;
        this.maxAttempts = maxAttempts;
    }

    // Le compteur partagé par les instances utilise une fenêtre d'une minute PostgreSQL.
    // Zéro signifie que la vérification peut continuer.
    public int retryAfterSeconds(String subject) {
        return jdbc.queryForObject("""
                INSERT INTO public.ticket_verification_limit AS limits (admin_subject, window_started, attempts)
                VALUES (?, date_trunc('minute', statement_timestamp()), 1)
                ON CONFLICT (admin_subject) DO UPDATE SET
                    attempts = CASE WHEN EXCLUDED.window_started > limits.window_started THEN 1
                                    ELSE LEAST(limits.attempts + 1, ?) END,
                    window_started = GREATEST(limits.window_started, EXCLUDED.window_started)
                RETURNING CASE WHEN attempts <= ? THEN 0 ELSE
                    GREATEST(1, CEIL(EXTRACT(EPOCH FROM
                        (window_started + interval '1 minute' - clock_timestamp()))))::integer END
                """, Integer.class, subject, (long) maxAttempts + 1, maxAttempts);
    }
}
