package com.ticketflow.customerservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * All /api/customers endpoints require a JWT.
 * ADMIN: create, list, delete. Owner or ADMIN: read and update a profile (checked in the controller).
 * /me: CUSTOMER role. Preferences: owner only.
 * /api/v1/internal: service role and Booking client only. Other paths (actuator, swagger, demo config endpoint) stay open.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/internal/customers/*/eligibility")
                                .access(serviceClient("booking-service-m2m", "ROLE_customer:eligibility:read"))
                        .requestMatchers("/api/v1/internal/customers/*/notification-recipient")
                                .access(serviceClient("notification-service-m2m", "ROLE_customer:notification:read"))
                        .requestMatchers("/api/v1/internal/**").denyAll()
                        // before the generic /api/customers/* rules, which also match "me"
                        .requestMatchers("/api/customers/me", "/api/customers/me/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/customers/closure-requests", "/api/customers/closure-requests/**").hasRole("ADMIN")
                        .requestMatchers("/api/customers/*/preferences").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/customers").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/customers").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.HEAD, "/api/customers").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/customers/*").hasRole("ADMIN")
                        .requestMatchers("/api/customers/*").authenticated()
                        .anyRequest().permitAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(authenticationConverter())));
        return http.build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> serviceClient(String client, String role) {
        return (authentication, context) -> new AuthorizationDecision(
                authentication.get() instanceof JwtAuthenticationToken token
                        && client.equals(token.getToken().getClaimAsString("azp"))
                        && token.getAuthorities().stream()
                                .anyMatch(a -> role.equals(a.getAuthority())));
    }

    private static JwtAuthenticationConverter authenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakRealmRolesConverter());
        return converter;
    }
}
