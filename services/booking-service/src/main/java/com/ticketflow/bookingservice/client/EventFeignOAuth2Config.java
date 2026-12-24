package com.ticketflow.bookingservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

public class EventFeignOAuth2Config {

    @Bean
    RequestInterceptor eventOAuth2Interceptor(
            ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clientService) {

        var manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(
                        registrations, clientService);

        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder()
                        .clientCredentials()
                        .build()
        );

        return template -> {
            var request = OAuth2AuthorizeRequest
                    .withClientRegistrationId("booking-m2m")
                    .principal("booking-service")
                    .build();

            var client = manager.authorize(request);

            if (client == null) {
                throw new IllegalStateException(
                        "Unable to obtain Booking M2M access token"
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