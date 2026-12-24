package com.ticketflow.bookingservice.config;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class BookingSecurityConfig {

    @Bean
    SecurityFilterChain bookingSecurityFilterChain(
            HttpSecurity http,
            @Value("${booking.security.notification-client-id:notification-service-m2m}") String notificationClientId,
            @Value("${booking.security.notification-audience:booking-service}") String notificationAudience
    ) throws Exception {
        var createBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/bookings");
        var getBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, "/api/v1/bookings/{id}");
        var listBookings = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, "/api/v1/me/bookings");
        var cancelBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/bookings/{id}/cancel");
        // Exact matchers: no blanket permission is granted on /api/v1/internal/**.
        var notificationSnapshot = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET,
                        "/api/v1/internal/bookings/{bookingId}/notification-snapshot");
        var eventBookings = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET,
                        "/api/v1/internal/events/{eventId}/bookings");
        http.securityMatcher(new OrRequestMatcher(
                        createBooking, getBooking, listBookings, cancelBooking,
                        notificationSnapshot, eventBookings
                ))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(notificationSnapshot, eventBookings)
                        .hasRole("BOOKING_NOTIFICATION_READ")
                        .anyRequest().authenticated())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.ignoringRequestMatchers(createBooking, cancelBooking))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                        .jwtAuthenticationConverter(
                                notificationAwareConverter(notificationClientId, notificationAudience))));
        return http.build();
    }

    /**
     * Keeps the existing user-JWT behaviour (authenticated principal from the "sub" claim)
     * and additionally grants ROLE_BOOKING_NOTIFICATION_READ only when the token carries the
     * validated realm role, the authorized notification client identity ("azp") and the
     * required audience. The resource server already validates signature, issuer and audience;
     * the audience check below fails closed even if the decoder is bypassed.
     */
    private static JwtAuthenticationConverter notificationAwareConverter(
            String notificationClientId, String notificationAudience
    ) {
        var converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName(JwtClaimNames.SUB);
        converter.setJwtGrantedAuthoritiesConverter(jwt ->
                notificationAuthorities(jwt, notificationClientId, notificationAudience));
        return converter;
    }

    private static List<GrantedAuthority> notificationAuthorities(
            org.springframework.security.oauth2.jwt.Jwt jwt,
            String notificationClientId,
            String notificationAudience
    ) {
        Object realmAccess = jwt.getClaims().get("realm_access");
        Collection<?> roles = realmAccess instanceof Map<?, ?> realm
                && realm.get("roles") instanceof Collection<?> candidates
                ? candidates : List.of();
        List<String> audiences = jwt.getClaimAsStringList("aud");
        String authorizedParty = jwt.getClaimAsString("azp");
        boolean roleGranted = roles.contains("booking:notification:read");
        boolean authorizedClient = notificationClientId.equals(authorizedParty);
        boolean audienceMatches = audiences != null && audiences.contains(notificationAudience);
        if (roleGranted && authorizedClient && audienceMatches) {
            return List.of(new SimpleGrantedAuthority("ROLE_BOOKING_NOTIFICATION_READ"));
        }
        return List.of();
    }
}
