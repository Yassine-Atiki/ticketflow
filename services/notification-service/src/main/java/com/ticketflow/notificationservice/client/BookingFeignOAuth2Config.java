package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Feign configuration for the Booking Service client (validated internal contract:
 * notification-service-m2m client credentials, realm role booking:notification:read,
 * audience booking-api). Instantiated only when notification.booking.enabled=true.
 * Token retrieval happens per request and must fail closed.
 */
public class BookingFeignOAuth2Config {

    public static final String REGISTRATION_ID = "notification-booking-m2m";
    public static final String PRINCIPAL = "notification-service";

    BookingFeignOAuth2Config() {
    }

    @Bean
    RequestInterceptor bookingOAuth2Interceptor(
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
