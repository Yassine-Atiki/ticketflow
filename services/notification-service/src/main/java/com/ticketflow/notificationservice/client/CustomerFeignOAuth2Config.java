package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Feign configuration for the Customer Service client. Lives in the Feign child context and is
 * only instantiated when notification.customer.enabled=true, so deployments without Keycloak
 * configuration still boot. Token retrieval happens per request and must fail closed.
 */
public class CustomerFeignOAuth2Config {

    static final String REGISTRATION_ID = "notification-m2m";
    static final String PRINCIPAL = "notification-service";

    CustomerFeignOAuth2Config() {
    }

    @Bean
    RequestInterceptor customerOAuth2Interceptor(
            ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clientService
    ) {
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(
                registrations, clientService);
        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder()
                        .clientCredentials()
                        .build());
        return new CustomerOAuth2RequestInterceptor(manager);
    }
}
