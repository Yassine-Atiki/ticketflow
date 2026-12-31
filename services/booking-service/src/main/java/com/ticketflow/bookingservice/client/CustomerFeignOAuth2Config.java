package com.ticketflow.bookingservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;

public class CustomerFeignOAuth2Config {

    @Bean
    RequestInterceptor customerOAuth2Interceptor(
            ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clientService
    ) {
        var manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(
                        registrations, clientService
                );

        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder()
                        .clientCredentials()
                        .build()
        );

        return template -> {
            var request = OAuth2AuthorizeRequest
                    .withClientRegistrationId("booking-customer-m2m")
                    .principal("booking-service")
                    .build();

            var client = manager.authorize(request);

            if (client == null) {
                throw new OAuth2AuthorizationException(
                        new OAuth2Error("customer_m2m_token_unavailable")
                );
            }

            template.removeHeader("Authorization");

            template.header(
                    "Authorization",
                    "Bearer " + client.getAccessToken().getTokenValue()
            );
        };
    }
}