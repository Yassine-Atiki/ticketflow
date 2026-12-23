package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loads the full context with the Customer Service integration enabled, as it will run once
 * Keycloak serves the notification-service-m2m client. No network call is issued: the token
 * endpoint points to an unroutable address and no delivery is triggered.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "notification.customer.enabled=true",
        "notification.customer.base-url=http://customer-service.invalid:8081",
        "spring.security.oauth2.client.registration.notification-m2m.provider=keycloak",
        "spring.security.oauth2.client.registration.notification-m2m.client-id=notification-service-m2m",
        "spring.security.oauth2.client.registration.notification-m2m.client-secret=test-secret",
        "spring.security.oauth2.client.registration.notification-m2m.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.registration.notification-m2m.client-authentication-method=client_secret_basic",
        "spring.security.oauth2.client.registration.notification-m2m.scope[0]=customer-api",
        "spring.security.oauth2.client.registration.notification-m2m.scope[1]=roles",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://127.0.0.1:1/token"
})
class CustomerIntegrationContextTests {

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @Test
    void exposesTheFeignClientAndTheRecipientAdapter() {
        assertThat(context.getBean(CustomerClient.class)).isNotNull();
        assertThat(context.getBean(CustomerRecipientLookup.class))
                .isInstanceOf(BookingConfirmationEmailPreparer.RecipientLookup.class);
        assertThatThrownBy(() -> context.getBean(
                        com.ticketflow.notificationservice.client.BookingNotificationClient.class))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> context.getBean(
                        com.ticketflow.notificationservice.client.EventNotificationClient.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    void keepsTechnicalEndpointsReachableAndBusinessPathsDenied() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var base = URI.create("http://localhost:" + port);
            var health = client.send(HttpRequest.newBuilder(base.resolve("/actuator/health")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(health.statusCode()).isEqualTo(200);
            var denied = client.send(HttpRequest.newBuilder(base.resolve("/api/v1/internal/customers/x")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(denied.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void keepsTheKafkaListenerDisabledUntilItIsEnabled() {
        assertThatThrownBy(() -> context.getBean(BookingConfirmedListener.class))
                .isInstanceOf(Exception.class);
    }
}
