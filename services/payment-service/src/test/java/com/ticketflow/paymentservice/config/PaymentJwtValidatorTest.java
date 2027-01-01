package com.ticketflow.paymentservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class PaymentJwtValidatorTest {

    private static final String ISSUER = "http://localhost:8180/realms/ticketflow";

    @Test
    void acceptsATokenWithIssuerAudienceAndSubject() {
        var result = PaymentSecurityConfiguration.paymentJwtValidator(ISSUER, "payment-service")
                .validate(jwt(ISSUER, List.of("payment-service"), "aaaaaaaa-5717-4562-b3fc-2c963f66afa6"));

        assertThat(result.hasErrors()).isFalse();
    }

    @Test
    void rejectsAMissingPaymentAudience() {
        var result = PaymentSecurityConfiguration.paymentJwtValidator(ISSUER, "payment-service")
                .validate(jwt(ISSUER, List.of("mcp-tool-server"), "aaaaaaaa-5717-4562-b3fc-2c963f66afa6"));

        assertThat(result.hasErrors()).isTrue();
    }

    @Test
    void rejectsAMissingSubject() {
        var result = PaymentSecurityConfiguration.paymentJwtValidator(ISSUER, "payment-service")
                .validate(jwt(ISSUER, List.of("payment-service"), " "));

        assertThat(result.hasErrors()).isTrue();
    }

    @Test
    void rejectsAWrongIssuer() {
        var result = PaymentSecurityConfiguration.paymentJwtValidator(ISSUER, "payment-service")
                .validate(jwt("http://localhost:8180/realms/other", List.of("payment-service"),
                        "aaaaaaaa-5717-4562-b3fc-2c963f66afa6"));

        assertThat(result.hasErrors()).isTrue();
    }

    private static Jwt jwt(String issuer, List<String> audience, String subject) {
        Instant now = Instant.now();
        return new Jwt(
                "token",
                now,
                now.plusSeconds(300),
                Map.of("alg", "none"),
                Map.of(
                        "iss", issuer,
                        "aud", audience,
                        "sub", subject,
                        "exp", now.plusSeconds(300),
                        "iat", now));
    }
}
