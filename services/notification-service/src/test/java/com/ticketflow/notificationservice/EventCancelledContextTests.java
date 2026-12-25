package com.ticketflow.notificationservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies that the EventCancelled integration loads correctly when
 * {@code notification.event-cancelled.enabled=true} and that all other
 * workers and listeners remain disabled in this configuration.
 *
 * <p>No network call is issued: the Booking base-URL and OAuth2 token endpoint
 * point to unroutable addresses. The test only checks Spring context wiring.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "notification.event-cancelled.enabled=true",
        "notification.booking.enabled=true",
        "notification.booking.base-url=http://booking-service.invalid:8083",
        "notification.event-cancelled.base-url=http://booking-service.invalid:8083",

        // OAuth2 client credentials for the Booking M2M call inside CancellationRecipientLookup
        "spring.security.oauth2.client.registration.notification-booking-m2m.provider=keycloak",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-id=notification-service-m2m",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-secret=test-secret",
        "spring.security.oauth2.client.registration.notification-booking-m2m.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-authentication-method=client_secret_basic",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[0]=booking-api",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[1]=roles",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://127.0.0.1:1/token",

        // Kafka broker must be declared; uses embedded properties from test application.yaml
        "spring.kafka.bootstrap-servers=localhost:29092"
})
class EventCancelledContextTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void exposesListenerAndProcessorAndLookup() {
        assertThat(context.getBean(EventCancelledListener.class)).isNotNull();
        assertThat(context.getBean(EventCancelledProcessor.class)).isNotNull();
        assertThat(context.getBean(CancellationRecipientLookup.class)).isNotNull();
        assertThat(context.getBean(EventCancelledKafkaConfiguration.class)).isNotNull();
    }

    @Test
    void keepsUnrelatedComponentsDisabled() {
        // Customer integration off
        assertThatThrownBy(() -> context.getBean(CustomerRecipientLookup.class))
                .isInstanceOf(Exception.class);
        // Event integration off
        assertThatThrownBy(() -> context.getBean(EventNotificationLookup.class))
                .isInstanceOf(Exception.class);
        // Delivery workers off
        assertThatThrownBy(() -> context.getBean(BookingConfirmedListener.class))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> context.getBean(BookingConfirmationDelivery.class))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> context.getBean(EventReminderWorker.class))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> context.getBean(EventChangeNoticeWorker.class))
                .isInstanceOf(Exception.class);
        // EventUpdated listener off
        assertThatThrownBy(() -> context.getBean(EventUpdatedListener.class))
                .isInstanceOf(Exception.class);
    }
}
