package com.ticketflow.eventservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KeycloakRealmRolesConverterTest {

    private final KeycloakRealmRolesConverter converter =
            new KeycloakRealmRolesConverter(
                    "ORGANIZER", "ADMIN",
                    "booking-service-m2m", "booking-sub",
                    "notification-service-m2m", "notification-sub"
            );

    @Test
    void autoriseLeCompteNotificationConfigureAvecLeRoleRequis() {
        var jwt = token("notification-service-m2m", "notification-sub",
                List.of("event:notification:read"));

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("EVENT_NOTIFICATION_READ");
    }

    @Test
    void refuseNotificationSiLeClientLeSujetOuLeRoleDiffere() {
        var roles = List.of("event:notification:read");

        assertThat(converter.convert(token("other-client", "notification-sub", roles)))
                .isEmpty();
        assertThat(converter.convert(token("notification-service-m2m", "other-sub", roles)))
                .isEmpty();
        assertThat(converter.convert(token(
                "notification-service-m2m", "notification-sub", List.of())))
                .isEmpty();
    }

    @Test
    void laisseNotificationDesactiveeQuandLaConfigurationEstVide() {
        var converterSansNotification = new KeycloakRealmRolesConverter(
                "ORGANIZER", "ADMIN", "booking-service-m2m", "booking-sub"
        );
        var jwt = token("notification-service-m2m", "notification-sub",
                List.of("event:notification:read"));

        assertThat(converterSansNotification.convert(jwt)).isEmpty();
    }

    @Test
    void conserveAutorisationDuCompteBooking() {
        var jwt = token("booking-service-m2m", "booking-sub", List.of());

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("BOOKING_CAPACITY");
    }

    @Test
    void conserveLesRolesOrganisateurEtAdmin() {
        var jwt = token("ticketflow-postman", "organizer-sub",
                List.of("ORGANIZER", "ADMIN"));

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ORGANIZER", "ROLE_ADMIN");
    }

    private Jwt token(String clientId, String subject, List<String> roles) {
        return Jwt.withTokenValue("test")
                .header("alg", "RS256")
                .subject(subject)
                .claim("azp", clientId)
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }
    @Test
    void refuseUnAutreSujetDuClientBooking() {
        var jwt = token("booking-service-m2m", "other-sub",
                List.of("ADMIN", "ORGANIZER"));

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_ORGANIZER");
    }

    @Test
    void refuseUnAutreClientBookingEtLaConfigurationVide() {
        var jwt = token("other-client", "booking-sub", List.of("CUSTOMER"));
        assertThat(converter.convert(jwt)).isEmpty();

        var converterSansBooking = new KeycloakRealmRolesConverter(
                "ORGANIZER", "ADMIN", "", ""
        );
        var jwtBooking = token("booking-service-m2m", "booking-sub", List.of());
        assertThat(converterSansBooking.convert(jwtBooking)).isEmpty();
    }
}