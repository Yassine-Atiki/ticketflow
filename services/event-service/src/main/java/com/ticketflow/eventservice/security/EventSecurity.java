package com.ticketflow.eventservice.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class EventSecurity {

    @Bean
    SecurityFilterChain eventSecurityFilterChain(
            HttpSecurity http,
            @Value("${event.security.issuer-uri:}") String issuer,
            @Value("${event.security.audience:}") String audience,
            @Value("${event.security.organizer-role:ORGANIZER}") String organizerRole,
            @Value("${event.security.admin-role:ADMIN}") String adminRole,
            @Value("${event.security.booking-client-id:}") String bookingClientId,
            @Value("${event.security.booking-subject:}") String bookingSubject
    ) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/events", "/api/v1/events/{id}",
                                "/actuator/health", "/swagger-ui.html", "/swagger-ui/**",
                                "/openapi.yml", "/v3/api-docs/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/events").hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/events/{id}/publish",
                                "/api/v1/events/{id}/close", "/api/v1/events/{id}/cancel")
                                .hasAnyRole("ORGANIZER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/internal/events/{id}/capacity/reservations")
                                .hasAuthority("BOOKING_CAPACITY")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/internal/events/{id}/capacity/reservations/{bookingId}")
                                .hasAuthority("BOOKING_CAPACITY")
                        .anyRequest().denyAll());

        if (issuer.isBlank() != audience.isBlank()) {
            throw new IllegalStateException("Configurez ensemble l'issuer JWT et l'audience Event.");
        }
        if (bookingClientId.isBlank() != bookingSubject.isBlank()) {
            throw new IllegalStateException("Configurez ensemble le client et le sujet du compte de service Booking.");
        }
        if (!issuer.isBlank()) {
            var converter = new JwtAuthenticationConverter();
            converter.setPrincipalClaimName(JwtClaimNames.SUB);
            converter.setJwtGrantedAuthoritiesConverter(jwt ->
                    authorities(jwt, organizerRole, adminRole, bookingClientId, bookingSubject));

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

    Collection<GrantedAuthority> authorities(
            Jwt jwt, String organizerRole, String adminRole,
            String bookingClientId, String bookingSubject
    ) {
        var authorities = new ArrayList<GrantedAuthority>();
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> realm && realm.get("roles") instanceof Collection<?> roles) {
            if (roles.contains(organizerRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ORGANIZER"));
            }
            if (roles.contains(adminRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
            }
        }
        if (!bookingClientId.isBlank() && !bookingSubject.isBlank()
                && bookingClientId.equals(jwt.getClaims().get("azp"))
                && bookingSubject.equals(jwt.getSubject())) {
            authorities.add(new SimpleGrantedAuthority("BOOKING_CAPACITY"));
        }
        return authorities;
    }
}
