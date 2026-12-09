package com.ticketflow.bookingservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

import static org.springframework.security.config.Customizer.withDefaults;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class BookingSecurityConfig {

    @Bean
    SecurityFilterChain bookingSecurityFilterChain(HttpSecurity http) throws Exception {
        var createBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/bookings");

        var getBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, "/api/v1/bookings/{id}");

        var listBookings = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, "/api/v1/me/bookings");

        var cancelBooking = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/bookings/{id}/cancel");

        http.securityMatcher(new OrRequestMatcher(
                        createBooking, getBooking, listBookings, cancelBooking
                ))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.ignoringRequestMatchers(createBooking, cancelBooking))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(withDefaults()));

        return http.build();
    }
}