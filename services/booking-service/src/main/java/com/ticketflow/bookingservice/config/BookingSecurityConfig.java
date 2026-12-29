package com.ticketflow.bookingservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class BookingSecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain bookingInternalSecurityFilterChain(
            HttpSecurity http,
            @Value("${booking.security.payment-client-id:payment-service-m2m}") String paymentClientId,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String issuer,
            @Value("${booking.security.jwk-set-uri:${BOOKING_JWT_JWK_SET_URI:}}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.audiences[0]:booking-service}") String audience
    ) throws Exception {
        http.securityMatcher("/api/v1/internal/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority("PAYMENT_BOOKING_READ"))
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {
                    jwt.jwtAuthenticationConverter(internalConverter(paymentClientId));
                    NimbusJwtDecoder decoder = bookingJwtDecoder(issuer, jwkSetUri, audience, paymentClientId);
                    if (decoder != null) {
                        jwt.decoder(decoder);
                    }
                }));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain bookingSecurityFilterChain(
            HttpSecurity http,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String issuer,
            @Value("${booking.security.jwk-set-uri:${BOOKING_JWT_JWK_SET_URI:}}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.audiences[0]:booking-service}") String audience
    ) throws Exception {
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
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {
                    NimbusJwtDecoder decoder = bookingJwtDecoder(issuer, jwkSetUri, audience, null);
                    if (decoder != null) {
                        jwt.decoder(decoder);
                    }
                }));

        return http.build();
    }

    private static NimbusJwtDecoder bookingJwtDecoder(
            String issuer, String jwkSetUri, String audience, String paymentClientId
    ) {
        if (issuer == null || issuer.isBlank()) {
            return null;
        }
        String jwkUri = (jwkSetUri == null || jwkSetUri.isBlank())
                ? issuer + "/protocol/openid-connect/certs"
                : jwkSetUri;
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkUri).build();
        if (paymentClientId == null) {
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer(issuer),
                    audienceValidator(audience)
            ));
        } else {
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer(issuer),
                    audienceValidator(audience),
                    paymentClientValidator(paymentClientId)
            ));
        }
        return decoder;
    }

    private static JwtAuthenticationConverter internalConverter(String paymentClientId) {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            if (paymentClientId.equals(jwt.getClaimAsString("azp"))
                    || paymentClientId.equals(jwt.getClaimAsString("client_id"))) {
                return java.util.List.of(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("PAYMENT_BOOKING_READ")
                );
            }
            return java.util.List.of();
        });
        return converter;
    }

    private static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
        return jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Booking audience missing", null));
    }

    private static OAuth2TokenValidator<Jwt> paymentClientValidator(String paymentClientId) {
        return jwt -> paymentClientId.equals(jwt.getClaimAsString("azp"))
                || paymentClientId.equals(jwt.getClaimAsString("client_id"))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Payment client missing", null));
    }
}
