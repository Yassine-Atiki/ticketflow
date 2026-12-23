package com.ticketflow.ticketservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TicketSecurityConfigurationTests {
    private static final String ISSUER = "http://localhost:8180/realms/ticketflow";

    @Test
    void acceptsOnlyAnUnexpiredTicketAudienceFromTheExpectedIssuer() {
        var validator = TicketSecurityConfiguration.ticketJwtValidator(ISSUER, "ticket-service");
        assertFalse(validator.validate(token(ISSUER, "ticket-service", Instant.now().plusSeconds(60)))
                .hasErrors());
        assertTrue(validator.validate(token(ISSUER, "booking-service", Instant.now().plusSeconds(60)))
                .hasErrors());
        assertTrue(validator.validate(token("http://other/realms/ticketflow", "ticket-service",
                Instant.now().plusSeconds(60))).hasErrors());
        assertTrue(validator.validate(token(ISSUER, "ticket-service", Instant.now().minusSeconds(120)))
                .hasErrors());
        var noAudience = Jwt.withTokenValue("test").header("alg", "RS256").issuer(ISSUER)
                .subject("customer-a").expiresAt(Instant.now().plusSeconds(60)).build();
        assertTrue(validator.validate(noAudience).hasErrors());
        var noSubject = Jwt.withTokenValue("test").header("alg", "RS256").issuer(ISSUER)
                .audience(List.of("ticket-service")).expiresAt(Instant.now().plusSeconds(60)).build();
        assertTrue(validator.validate(noSubject).hasErrors());
    }

    private Jwt token(String issuer, String audience, Instant expiry) {
        return Jwt.withTokenValue("test")
                .header("alg", "RS256")
                .issuer(issuer)
                .issuedAt(Instant.now().minusSeconds(300))
                .expiresAt(expiry)
                .audience(List.of(audience))
                .subject("customer-a")
                .build();
    }
}
