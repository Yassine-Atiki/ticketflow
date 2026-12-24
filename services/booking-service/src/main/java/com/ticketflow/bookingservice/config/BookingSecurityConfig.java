package com.ticketflow.bookingservice.config;

import com.ticketflow.bookingservice.web.BookingController;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(
        type = ConditionalOnWebApplication.Type.SERVLET
)
public class BookingSecurityConfig {

    private static final String NOTIFICATION_AUTHORITY =
            "ROLE_BOOKING_NOTIFICATION_READ";

    @Bean
    SecurityFilterChain bookingSecurityFilterChain(
            HttpSecurity http,
            ObjectMapper objectMapper,
            @Value("${booking.security.notification-client-id:notification-service-m2m}")
            String notificationClientId,
            @Value("${booking.security.notification-audience:booking-service}")
            String notificationAudience
    ) throws Exception {

        var notificationSnapshot =
                PathPatternRequestMatcher.withDefaults().matcher(
                        HttpMethod.GET,
                        "/api/v1/internal/bookings/{bookingId}/notification-snapshot"
                );

        var eventBookings =
                PathPatternRequestMatcher.withDefaults().matcher(
                        HttpMethod.GET,
                        "/api/v1/internal/events/{eventId}/bookings"
                );

        var cancellationRecipients =
                PathPatternRequestMatcher.withDefaults().matcher(
                        HttpMethod.GET,
                        "/api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients"
                );

        http.csrf(AbstractHttpConfigurer::disable)

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        ))

                .exceptionHandling(errors -> errors

                        .authenticationEntryPoint(
                                (request, response, exception) ->
                                        writeError(
                                                response,
                                                HttpStatus.UNAUTHORIZED,
                                                "UNAUTHORIZED",
                                                "Authentification requise.",
                                                request.getRequestURI(),
                                                objectMapper
                                        )
                        )

                        .accessDeniedHandler(
                                (request, response, exception) ->
                                        writeError(
                                                response,
                                                HttpStatus.FORBIDDEN,
                                                "FORBIDDEN",
                                                notificationSnapshot.matches(request)
                                                        || eventBookings.matches(request)
                                                        || cancellationRecipients.matches(request)
                                                        ? "Accès au service interne refusé."
                                                        : "Le rôle CUSTOMER est requis pour les réservations.",
                                                request.getRequestURI(),
                                                objectMapper
                                        )
                        )
                )

                .authorizeHttpRequests(auth -> auth

                        .dispatcherTypeMatchers(
                                DispatcherType.ERROR
                        ).permitAll()

                        // Endpoints techniques
                        .requestMatchers(
                                HttpMethod.GET,
                                "/actuator/health",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/openapi.yml"
                        ).permitAll()

                        // Endpoints internes Notification
                        .requestMatchers(
                                notificationSnapshot,
                                eventBookings, cancellationRecipients
                        ).hasRole("BOOKING_NOTIFICATION_READ")

                        // Endpoints métier Customer
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/bookings",
                                "/api/v1/bookings/{id}/cancel"
                        ).hasRole("CUSTOMER")

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bookings/{id}",
                                "/api/v1/me/bookings"
                        ).hasRole("CUSTOMER")

                        // Refus de toute autre route
                        .anyRequest().denyAll()
                )

                .oauth2ResourceServer(oauth2 ->
                        oauth2.jwt(jwt ->
                                jwt.jwtAuthenticationConverter(
                                        bookingJwtAuthenticationConverter(
                                                notificationClientId,
                                                notificationAudience
                                        )
                                )
                        )
                );

        return http.build();
    }

    static JwtAuthenticationConverter bookingJwtAuthenticationConverter() {

        return bookingJwtAuthenticationConverter(
                "notification-service-m2m",
                "booking-service"
        );
    }

    static JwtAuthenticationConverter bookingJwtAuthenticationConverter(
            String notificationClientId,
            String notificationAudience
    ) {

        var converter = new JwtAuthenticationConverter();

        converter.setPrincipalClaimName(JwtClaimNames.SUB);

        var realmRolesConverter = new KeycloakRealmRolesConverter();

        converter.setJwtGrantedAuthoritiesConverter(jwt -> {

            var authorities = new ArrayList<>(
                    realmRolesConverter.convert(jwt)
            );

            // La permission interne ne peut pas être accordée
            // directement par un rôle portant le même nom.
            authorities.removeIf(authority ->
                    NOTIFICATION_AUTHORITY.equals(
                            authority.getAuthority()
                    )
            );

            boolean roleGranted = authorities.stream()
                    .anyMatch(authority ->
                            "ROLE_booking:notification:read"
                                    .equals(authority.getAuthority())
                    );

            boolean authorizedClient = notificationClientId.equals(
                    jwt.getClaimAsString("azp")
            );

            var audiences = jwt.getClaimAsStringList("aud");

            boolean audienceMatches = audiences != null
                    && audiences.contains(notificationAudience);

            if (roleGranted && authorizedClient && audienceMatches) {

                authorities.add(
                        new SimpleGrantedAuthority(
                                NOTIFICATION_AUTHORITY
                        )
                );
            }

            return authorities;
        });

        return converter;
    }

    private static void writeError(
            HttpServletResponse response,
            HttpStatus status,
            String code,
            String message,
            String path,
            ObjectMapper objectMapper
    ) throws IOException {

        response.setStatus(status.value());
        response.setContentType(
                MediaType.APPLICATION_JSON_VALUE
        );

        objectMapper.writeValue(
                response.getOutputStream(),
                new BookingController.ErrorResponse(
                        code,
                        message,
                        Instant.now(),
                        path
                )
        );
    }
}