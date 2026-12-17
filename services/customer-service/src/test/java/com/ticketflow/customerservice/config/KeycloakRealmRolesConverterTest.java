package com.ticketflow.customerservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRealmRolesConverterTest {

    private final KeycloakRealmRolesConverter converter = new KeycloakRealmRolesConverter();

    private static Jwt.Builder token() {
        return Jwt.withTokenValue("t").header("alg", "none").subject("s");
    }

    @Test
    void mapsRealmRolesToRoleAuthorities() {
        Jwt jwt = token().claim("realm_access", Map.of("roles", List.of("ADMIN", "CUSTOMER"))).build();

        assertThat(converter.convert(jwt))
                .extracting(a -> a.getAuthority())
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_CUSTOMER");
    }

    @Test
    void noRealmAccessMeansNoAuthority() {
        assertThat(converter.convert(token().claim("x", "y").build())).isEmpty();
    }
}
