package com.ticketflow.notificationservice.client;

import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Contract agreed with the Customer Service team:
 * GET /api/v1/internal/customers/{customerId}/notification-recipient
 * where customerId is the Keycloak subject (JWT "sub").
 * The endpoint is protected by the realm role customer:notification:read
 * and called with the notification-service-m2m OAuth2 client credentials.
 */
@FeignClient(
        name = "customer-service",
        contextId = "notificationCustomerClient",
        url = "${notification.customer.base-url:http://localhost:8081}",
        configuration = CustomerFeignOAuth2Config.class
)
public interface CustomerClient {

    @GetMapping("/api/v1/internal/customers/{customerId}/notification-recipient")
    CustomerRecipientResponse findRecipient(@PathVariable("customerId") UUID customerId);
}
