package com.ticketflow.paymentservice.client;

import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

public class BookingFeignConfig {

    @Bean
    @ConditionalOnProperty(name = "payment.booking.m2m.enabled", havingValue = "true", matchIfMissing = true)
    RequestInterceptor bookingM2mInterceptor(
            ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clientService) {
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clientService);
        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return template -> {
            var client = manager.authorize(OAuth2AuthorizeRequest
                    .withClientRegistrationId("payment-m2m")
                    .principal("payment-service")
                    .build());
            if (client == null) {
                throw new IllegalStateException("Unable to obtain Payment M2M access token");
            }
            template.removeHeader(HttpHeaders.AUTHORIZATION);
            template.header(HttpHeaders.AUTHORIZATION, "Bearer " + client.getAccessToken().getTokenValue());
        };
    }

    @Bean
    @ConditionalOnProperty(name = "payment.booking.m2m.enabled", havingValue = "false")
    RequestInterceptor bookingAuthorizationInterceptor(
            @Value("${payment.booking.m2m.enabled:true}") boolean ignored) {
        return template -> {
            var attributes = RequestContextHolder.getRequestAttributes();
            if (attributes instanceof ServletRequestAttributes servlet) {
                String authorization = servlet.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
                if (authorization != null && !authorization.isBlank()) {
                    template.header(HttpHeaders.AUTHORIZATION, authorization);
                }
            }
        };
    }
}
