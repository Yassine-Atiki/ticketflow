package com.ticketflow.eventservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EventSecurityTest {

    private final EventSecurity security = new EventSecurity();

    @Test
    void autoriseUniquementLeCompteDeServiceConfigure() {
        var jwt = token("client-test", "service-sub", List.of());
        assertThat(security.authorities(jwt, "ORGANIZER", "ADMIN", "client-test", "service-sub"))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("BOOKING_CAPACITY");
    }

    @Test
    void refuseUnAutreCompteDuMemeClient() {
        var jwt = token("client-test", "other-sub", List.of("ADMIN", "ORGANIZER"));
        assertThat(security.authorities(jwt, "ORGANIZER", "ADMIN", "client-test", "service-sub"))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_ORGANIZER");
    }

    @Test
    void refuseUnAutreClientEtLaConfigurationVide() {
        var jwt = token("other-client", "service-sub", List.of("CUSTOMER"));
        assertThat(security.authorities(jwt, "ORGANIZER", "ADMIN", "client-test", "service-sub"))
                .isEmpty();
        assertThat(security.authorities(jwt, "ORGANIZER", "ADMIN", "", ""))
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
