package com.ticketflow.notificationservice.client;

import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/** Shared factory so every internal Feign client uses the same client-credentials manager setup. */
final class NotificationAuthorizedClientManagers {

    private NotificationAuthorizedClientManagers() {
    }

    static AuthorizedClientServiceOAuth2AuthorizedClientManager clientCredentials(
            ClientRegistrationRepository registrations, OAuth2AuthorizedClientService clientService
    ) {
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(
                registrations, clientService);
        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder()
                        .clientCredentials()
                        .build());
        return manager;
    }
}
