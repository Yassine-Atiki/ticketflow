package com.ticketflow.eventservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KeycloakRealmRolesConverterTest {

    private final KeycloakRealmRolesConverter converter = new KeycloakRealmRolesConverter(
            "ORGANIZER", "ADMIN", "client-test", "service-sub");

    @Test
    void autoriseUniquementLeCompteDeServiceConfigure() {
        var jwt = token("client-test", "service-sub", List.of());
        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("BOOKING_CAPACITY");
    }

    @Test
    void refuseUnAutreCompteDuMemeClient() {
        var jwt = token("client-test", "other-sub", List.of("ADMIN", "ORGANIZER"));
        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_ORGANIZER");
    }

    @Test
    void refuseUnAutreClientEtLaConfigurationVide() {
        var jwt = token("other-client", "service-sub", List.of("CUSTOMER"));
        assertThat(converter.convert(jwt))
                .isEmpty();
        assertThat(new KeycloakRealmRolesConverter("ORGANIZER", "ADMIN", "", "").convert(jwt))
                .isEmpty();
    }

    private Jwt token(String client, String subject, List<String> roles) {
        return Jwt.withTokenValue("test")
                .header("alg", "RS256")
                .subject(subject)
                .claim("azp", client)
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }
}
