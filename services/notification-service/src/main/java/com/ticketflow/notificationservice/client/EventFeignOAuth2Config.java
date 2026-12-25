package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Feign configuration for the Event Service client (validated internal contract:
 * notification-service-m2m client credentials, realm role event:notification:read,
 * JWT audience event-service). Instantiated only when notification.event.enabled=true.
 * Token retrieval happens per request and must fail closed.
 */
public class EventFeignOAuth2Config {

    public static final String REGISTRATION_ID = "notification-event-m2m";
    public static final String PRINCIPAL = "notification-service";

    EventFeignOAuth2Config() {
    }

    @Bean
    RequestInterceptor eventOAuth2Interceptor(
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
