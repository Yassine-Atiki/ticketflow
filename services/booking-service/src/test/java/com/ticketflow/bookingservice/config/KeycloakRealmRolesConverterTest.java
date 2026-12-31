package com.ticketflow.bookingservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeycloakRealmRolesConverterTest {

    private final KeycloakRealmRolesConverter converter = new KeycloakRealmRolesConverter();

    @Test
    void convertitLesRolesRealmEnAutoritesSpring() {
        var jwt = token(Map.of("roles", List.of("CUSTOMER", "ADMIN")));
        var authorities = converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();

        assertEquals(List.of("ROLE_CUSTOMER", "ROLE_ADMIN"), authorities);
    }

    @Test
    void renvoieUneListeVideSansClaimRealmAccess() {
        assertTrue(converter.convert(token(Map.of())).isEmpty());
    }

    @Test
    void ignoreLesRolesNonTextuelsEtVides() {
        var jwt = token(Map.of("roles", List.of("CUSTOMER", 12, " ")));
        var authorities = converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();

        assertEquals(List.of("ROLE_CUSTOMER"), authorities);
    }

    @Test
    void leClaimSubResteLidentiteDuClient() {
        var sub = UUID.randomUUID().toString();
        var jwt = token(sub, Map.of("roles", List.of("CUSTOMER")));

        assertEquals(sub, jwt.getSubject());
    }

    private Jwt token(Object realmAccess) {
        return token(UUID.randomUUID().toString(), realmAccess);
    }

    private Jwt token(String sub, Object realmAccess) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject(sub)
                .claim("realm_access", realmAccess)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }
}
