package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Feign configuration for the Customer Service client. Lives in the Feign child context and is
 * only instantiated when notification.customer.enabled=true, so deployments without Keycloak
 * configuration still boot. Token retrieval happens per request and must fail closed.
 */
public class CustomerFeignOAuth2Config {

    public static final String REGISTRATION_ID = "notification-m2m";
    public static final String PRINCIPAL = "notification-service";

    CustomerFeignOAuth2Config() {
    }

    @Bean
    RequestInterceptor customerOAuth2Interceptor(
            ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clientService
    ) {
        return new NotificationOAuth2RequestInterceptor(
                NotificationAuthorizedClientManagers.clientCredentials(registrations, clientService),
                REGISTRATION_ID,
                PRINCIPAL
        );
    }
}
