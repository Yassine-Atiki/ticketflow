package com.ticketflow.mcptoolserver;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@TestConfiguration
public class TestJwtDecoderConfiguration {

    public static final String CUSTOMER_TOKEN = "test-token";
    public static final String MCP_ONLY_TOKEN = "mcp-only-token";
    public static final String NO_ROLE_TOKEN = "no-role-token";
    public static final String TECHNICAL_TOKEN = "technical-token";
    public static final String WRONG_AUDIENCE_TOKEN = "wrong-audience-token";
    public static final String ADMIN_TOKEN = "admin-token";
    public static final String CUSTOMER_ADMIN_TOKEN = "customer-admin-token";

    @Bean
    @Primary
    JwtDecoder jwtDecoder() {
        return token -> {
            Jwt jwt = switch (token) {
                case CUSTOMER_TOKEN -> jwt(
                        token,
                        List.of("mcp-tool-server", "customer-service", "ticket-service", "booking-service", "payment-service"),
                        List.of("CUSTOMER"));
                case MCP_ONLY_TOKEN -> jwt(token, List.of("mcp-tool-server"), List.of("CUSTOMER"));
                case NO_ROLE_TOKEN -> jwt(
                        token,
                        List.of("mcp-tool-server", "customer-service", "ticket-service", "booking-service", "payment-service"),
                        List.of());
                case TECHNICAL_TOKEN -> jwt(token, List.of("mcp-tool-server"), List.of());
                case WRONG_AUDIENCE_TOKEN -> jwt(
                        token,
                        List.of("customer-service", "ticket-service", "booking-service", "payment-service"),
                        List.of("CUSTOMER"));
                case ADMIN_TOKEN -> jwt(
                        token,
                        List.of("mcp-tool-server", "customer-service", "ticket-service", "booking-service", "payment-service"),
                        List.of("ADMIN"));
                case CUSTOMER_ADMIN_TOKEN -> jwt(
                        token,
                        List.of("mcp-tool-server", "customer-service", "ticket-service", "booking-service", "payment-service"),
                        List.of("CUSTOMER", "ADMIN"));
                default -> throw new BadJwtException("Invalid token");
            };
            if (jwt.getAudience() == null || !jwt.getAudience().contains("mcp-tool-server")) {
                throw new BadJwtException("MCP audience missing");
            }
            return jwt;
        };
    }

    private static Jwt jwt(String token, List<String> audiences, List<String> roles) {
        Instant now = Instant.now();
        return Jwt.withTokenValue(token)
                .header("alg", "none")
                .subject("test-subject")
                .audience(audiences)
                .issuer("http://localhost:8180/realms/ticketflow")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }
}
