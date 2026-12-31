package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.EventNotificationClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Activates the authorized Event Service integration (OpenFeign + OAuth2 client credentials)
 * for the validated notification-snapshot contract. Disabled by default so contexts and tests
 * without Event Service or Keycloak still boot. Reminders and event-change deliveries stay
 * disabled until their business rules and complementary contracts are validated.
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = EventNotificationClient.class)
@ConditionalOnProperty(name = "notification.event.enabled", havingValue = "true")
class EventIntegrationConfiguration {
}
