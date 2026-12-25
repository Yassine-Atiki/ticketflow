package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Activates the authorized Customer Service integration (OpenFeign + OAuth2 client credentials).
 * Disabled by default: the local context, tests and deployments without Customer Service or
 * Keycloak must still start. Enable together with notification.delivery.enabled once the
 * notification-service-m2m client and the customer:notification:read role exist in the realm.
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = CustomerClient.class)
@ConditionalOnProperty(name = "notification.customer.enabled", havingValue = "true")
class CustomerIntegrationConfiguration {
}
