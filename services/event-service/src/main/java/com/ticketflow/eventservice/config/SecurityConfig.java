package com.ticketflow.eventservice.config;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import java.util.List;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfig {


    @Bean
    SecurityFilterChain eventSecurityFilterChain(
            HttpSecurity http,
            @Value("${event.security.issuer-uri:}") String issuer,
            @Value("${event.security.audience:}") String audience,
            @Value("${event.security.organizer-role:ORGANIZER}") String organizerRole,
            @Value("${event.security.admin-role:ADMIN}") String adminRole,
            @Value("${event.security.booking-client-id:}") String bookingClientId,
            @Value("${event.security.booking-subject:}") String bookingSubject,
            @Value("${event.security.notification-client-id:}") String notificationClientId,
            @Value("${event.security.notification-subject:}") String notificationSubject
    ) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/events",
                                "/api/v1/events/{id}",
                                "/actuator/health",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/openapi.yml",
                                "/v3/api-docs/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/events")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH,
                                "/api/v1/events/{id}/publish",
                                "/api/v1/events/{id}/close",
                                "/api/v1/events/{id}/cancel",
                                "/api/v1/events/{id}/archive",
                                "/api/v1/events/{id}/schedule")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/internal/events/{id}/capacity/reservations")
                        .hasAuthority("BOOKING_CAPACITY")
                        .requestMatchers(HttpMethod.DELETE,
                                "/api/v1/internal/events/{id}/capacity/reservations/{bookingId}")
                        .hasAuthority("BOOKING_CAPACITY")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/internal/events/{eventId}/notification-snapshot")
                        .hasAuthority("EVENT_NOTIFICATION_READ")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/categories",
                                "/api/v1/venues")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/categories",
                                "/api/v1/venues")
                        .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT,
                                "/api/v1/categories/{id}",
                                "/api/v1/venues/{id}")
                        .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/organizer/events")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/organizer/events",
                                "/api/v1/organizer/events/{id}")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/organizer/events/{id}")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/events",
                                "/api/v1/events/{id}/tiers")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/events/{id}/tiers/{tierId}")
                        .hasAnyRole("ORGANIZER", "ADMIN")
                        .anyRequest().denyAll());

        if (issuer.isBlank() != audience.isBlank()) {
            throw new IllegalStateException(
                    "Configurez ensemble l'issuer JWT et l'audience Event."
            );
        }
        if (bookingClientId.isBlank() != bookingSubject.isBlank()) {
            throw new IllegalStateException(
                    "Configurez ensemble le client et le sujet du compte de service Booking."
            );
        }
        if (notificationClientId.isBlank() != notificationSubject.isBlank()) {
            throw new IllegalStateException(
                    "Configurez ensemble le client et le sujet du compte de service Notification."
            );
        }

        if (!issuer.isBlank()) {
            var converter = new JwtAuthenticationConverter();
            converter.setPrincipalClaimName(JwtClaimNames.SUB);
            converter.setJwtGrantedAuthoritiesConverter(new KeycloakRealmRolesConverter(
                    organizerRole,
                    adminRole,
                    bookingClientId,
                    bookingSubject,
                    notificationClientId,
                    notificationSubject
            ));

            var decoder = new SupplierJwtDecoder(() -> {
                var validator = new DelegatingOAuth2TokenValidator<>(
                        JwtValidators.createDefaultWithIssuer(issuer),
                        new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                                values -> values != null && values.contains(audience)),
                        new JwtClaimValidator<String>(JwtClaimNames.SUB,
                                subject -> subject != null && !subject.isBlank())
                );
                var jwtDecoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
                jwtDecoder.setJwtValidator(validator);
                return jwtDecoder;
            });

            http.oauth2ResourceServer(server -> server.jwt(jwt ->
                    jwt.decoder(decoder).jwtAuthenticationConverter(converter)));
        }

        return http.build();
    }
}