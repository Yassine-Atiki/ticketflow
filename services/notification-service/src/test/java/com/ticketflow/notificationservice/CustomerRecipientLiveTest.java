package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test d'intégration réel Notification → Customer Service (branche feature/customer-notification-recipient, commit da80b46).
 *
 * <p>Activé uniquement si NOTIFICATION_CUSTOMER_LIVE=true. Nécessite :
 * <ul>
 *   <li>Customer Service actif sur NOTIFICATION_CUSTOMER_BASE_URL (défaut http://localhost:8082)</li>
 *   <li>Keycloak actif sur http://localhost:8180/realms/ticketflow</li>
 *   <li>NOTIFICATION_M2M_CLIENT_SECRET : secret du client notification-service-m2m</li>
 *   <li>NOTIFICATION_TEST_CUSTOMER_SUB : UUID Keycloak (sub) d'un profil existant</li>
 * </ul>
 *
 * <p>Vérifie que CustomerRecipientLookup obtient un token M2M via Keycloak,
 * appelle l'endpoint GET /api/v1/internal/customers/{sub}/notification-recipient
 * et mappe correctement les trois préférences.</p>
 */
@EnabledIfEnvironmentVariable(named = "NOTIFICATION_CUSTOMER_LIVE", matches = "true")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.cloud.config.enabled=false",
                "eureka.client.enabled=false",

                "notification.customer.enabled=true",
                "notification.customer.base-url=${NOTIFICATION_CUSTOMER_BASE_URL:http://localhost:8082}",
                "notification.booking.enabled=false",
                "notification.event.enabled=false",
                "notification.booking-listener.enabled=false",
                "notification.delivery.enabled=false",
                "notification.reminders.enabled=false",
                "notification.changes.enabled=false",
                "notification.email.provider=none",

                "spring.kafka.listener.auto-startup=false",

                "spring.datasource.url=jdbc:h2:mem:notif_customer_live;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "spring.datasource.username=sa",
                "spring.datasource.password=",

                "spring.security.oauth2.client.registration.notification-m2m.provider=keycloak",
                "spring.security.oauth2.client.registration.notification-m2m.client-id=notification-service-m2m",
                "spring.security.oauth2.client.registration.notification-m2m.client-secret=${NOTIFICATION_M2M_CLIENT_SECRET}",
                "spring.security.oauth2.client.registration.notification-m2m.authorization-grant-type=client_credentials",
                "spring.security.oauth2.client.registration.notification-m2m.client-authentication-method=client_secret_basic",
                "spring.security.oauth2.client.registration.notification-m2m.scope[0]=customer-api",
                "spring.security.oauth2.client.registration.notification-m2m.scope[1]=roles",
                "spring.security.oauth2.client.provider.keycloak.token-uri=http://localhost:8180/realms/ticketflow/protocol/openid-connect/token"
        }
)
class CustomerRecipientLiveTest {

    @Autowired
    private CustomerClient customerClient;

    @Autowired
    private CustomerRecipientLookup recipientLookup;

    private UUID customerSub() {
        return UUID.fromString(
                System.getenv().getOrDefault(
                        "NOTIFICATION_TEST_CUSTOMER_SUB",
                        "7b5d330a-93a3-4468-863d-68b6a56595fa"));
    }

    // -------------------------------------------------------------------------
    // CustomerClient direct — vérifie la couche Feign + OAuth2 brute
    // -------------------------------------------------------------------------

    @Test
    void customerClientObtainsTokenAndCallsRecipientEndpoint() {
        CustomerRecipientResponse response = customerClient.findRecipient(customerSub());

        assertThat(response).isNotNull();
        assertThat(response.email()).isNotBlank();
        assertThat(response.bookingConfirmationEnabled()).isNotNull();
        assertThat(response.remindersEnabled()).isNotNull();
        assertThat(response.eventChangesEnabled()).isNotNull();
    }

    // -------------------------------------------------------------------------
    // CustomerRecipientLookup — vérifie le mapping vers les interfaces métier
    // -------------------------------------------------------------------------

    @Test
    void lookupMapsBookingConfirmationPreference() {
        var recipient = recipientLookup.findByCustomerId(customerSub());

        assertThat(recipient).isPresent();
        assertThat(recipient.get().email()).isNotBlank();
        // La valeur reflète la préférence réelle ; on vérifie uniquement le type.
        assertThat(recipient.get().bookingConfirmationEnabled()).isInstanceOf(Boolean.class);
    }

    @Test
    void lookupMapsReminderPreference() {
        var recipient = recipientLookup.findReminderRecipient(customerSub());

        assertThat(recipient).isPresent();
        assertThat(recipient.get().email()).isNotBlank();
        assertThat(recipient.get().remindersEnabled()).isInstanceOf(Boolean.class);
    }

    @Test
    void lookupReturnsEmptyForUnknownCustomer() {
        UUID unknownSub = UUID.randomUUID();

        // CustomerRecipientLookup.findByCustomerId → 404 → Optional.empty()
        assertThat(recipientLookup.findByCustomerId(unknownSub)).isEmpty();
        assertThat(recipientLookup.findReminderRecipient(unknownSub)).isEmpty();
    }

    // -------------------------------------------------------------------------
    // Validation : les préférences reportent bien les valeurs définies sur le compte de test.
    // Les préférences du compte customer_test sont réinitialisées à toutes activées
    // avant d'exécuter ce test.
    // -------------------------------------------------------------------------

    @Test
    void allPreferencesEnabledOnTestAccount() {
        CustomerRecipientResponse response = customerClient.findRecipient(customerSub());

        // Le compte customer_test doit avoir ses préférences mises à true
        // par le script de préparation (PUT /api/customers/{id}/preferences).
        assertThat(response.bookingConfirmationEnabled()).isTrue();
        assertThat(response.remindersEnabled()).isTrue();
        assertThat(response.eventChangesEnabled()).isTrue();
    }
}
