package com.ticketflow.notificationservice;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Optional isolated live check of the real Resend adapter. It never runs during a normal
 * `mvn test`: it requires NOTIFICATION_RESEND_LIVE=true plus the three Resend variables,
 * sends exactly one confirmation-like email to the test recipient, uses the existing
 * adapter and its idempotency key, involves no Spring context, no Kafka, no database and
 * no Booking/Customer/Event/Keycloak dependency, and performs no blind retry: if the call
 * outcome is uncertain, the operator must inspect the provider dashboard before rerunning.
 * No API key, token or recipient is ever printed.
 */
@EnabledIfEnvironmentVariable(named = "NOTIFICATION_RESEND_LIVE", matches = "true")
class ResendEmailSenderLiveTest {

    private static final String[] REQUIRED = {
            "NOTIFICATION_RESEND_API_KEY", "NOTIFICATION_EMAIL_FROM", "NOTIFICATION_TEST_EMAIL_TO"
    };

    @Test
    void sendsOneFictitiousConfirmationThroughTheRealAdapter() {
        var apiKey = System.getenv("NOTIFICATION_RESEND_API_KEY");
        var from = System.getenv("NOTIFICATION_EMAIL_FROM");
        var to = System.getenv("NOTIFICATION_TEST_EMAIL_TO");
        var missing = java.util.Arrays.stream(REQUIRED)
                .filter(name -> {
                    String value = System.getenv(name);
                    return value == null || value.isBlank();
                })
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "Resend live test is missing environment variables: " + missing);
        }
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(10));
        var restClient = RestClient.builder()
                .baseUrl("https://api.resend.com")
                .requestFactory(factory)
                .build();
        BookingConfirmationDelivery.EmailSender sender =
                new ResendEmailSender(restClient, apiKey, from);
        UUID notificationId = UUID.randomUUID();
        var email = new BookingConfirmationEmailPreparer.ConfirmationEmail(
                to,
                "TicketFlow test Resend " + notificationId,
                "Test technique unique de l'adaptateur Resend. Identifiant : " + notificationId + "."
        );
        try {
            sender.send(notificationId, email);
        } catch (RuntimeException failure) {
            // Single attempt only: the provider may still have accepted the request.
            // Check the Resend dashboard for Idempotency-Key booking-confirmed/<notificationId>
            // before rerunning; never retry blindly and never print secrets.
            throw new IllegalStateException(
                    "Resend live send did not return a confirmed acceptance; inspect the provider "
                            + "dashboard for idempotency key booking-confirmed/" + notificationId
                            + " before rerunning this test", failure);
        }
        assertThat(notificationId).isNotNull();
    }
}
