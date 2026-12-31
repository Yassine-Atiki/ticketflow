package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Activates the authorized Booking Service integration (OpenFeign + OAuth2 client credentials)
 * for the validated notification-snapshot contract. Disabled by default so contexts and tests
 * without Booking Service or Keycloak still boot. Reminders and event-change deliveries stay
 * disabled until their complementary Event and Customer contracts are validated.
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = BookingNotificationClient.class)
@ConditionalOnProperty(name = "notification.booking.enabled", havingValue = "true")
class BookingIntegrationConfiguration {
}
