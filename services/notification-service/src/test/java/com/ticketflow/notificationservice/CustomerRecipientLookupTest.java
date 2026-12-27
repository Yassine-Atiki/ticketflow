package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerRecipientLookupTest {

    private static final UUID CUSTOMER_ID = UUID.fromString("0d70225a-40c8-4136-9d25-49a552529a30");

    @Test
    void mapsTheAuthorizedRecipientResponse() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse("customer@example.com", true, true, true, "EMAIL")));
        assertThat(lookup.findByCustomerId(CUSTOMER_ID)).contains(
                new BookingConfirmationEmailPreparer.Recipient("customer@example.com", true, NotificationChannel.EMAIL));
    }

    @Test
    void mapsAnExplicitlyDisabledConfirmationPreference() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse("customer@example.com", false, false, false, "EMAIL")));
        assertThat(lookup.findByCustomerId(CUSTOMER_ID)).contains(
                new BookingConfirmationEmailPreparer.Recipient("customer@example.com", false, NotificationChannel.EMAIL));
    }

    @Test
    void reportsAnAbsentPreferenceAsAnIncompleteResponse() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse("customer@example.com", null, true, true, "EMAIL")));
        assertThatThrownBy(() -> lookup.findByCustomerId(CUSTOMER_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void returnsAnEmptyRecipientWhenTheCustomerIsUnknown() {
        var lookup = new CustomerRecipientLookup(clientThrowing(notFound()));
        assertThat(lookup.findByCustomerId(CUSTOMER_ID)).isEmpty();
    }

    @Test
    void reportsAnIncompleteResponseAsARetryableFailure() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(" ", true, true, true, "EMAIL")));
        assertThatThrownBy(() -> lookup.findByCustomerId(CUSTOMER_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
        var nullBodyLookup = new CustomerRecipientLookup(clientReturning(null));
        assertThatThrownBy(() -> nullBodyLookup.findByCustomerId(CUSTOMER_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void wrapsHttpAndTimeoutFailuresWithoutLeakingTheResponse() {
        var lookup = new CustomerRecipientLookup(clientThrowing(serviceUnavailable()));
        assertThatThrownBy(() -> lookup.findByCustomerId(CUSTOMER_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Customer recipient lookup failed");
    }

    @Test
    void returnsEnabledReminderPreference() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com", false, true, false, "EMAIL")));

        var recipient = lookup.findReminderRecipient(CUSTOMER_ID)
                .orElseThrow();

        org.junit.jupiter.api.Assertions.assertEquals(
                Boolean.TRUE, recipient.remindersEnabled());
    }

    @Test
    void respectsDisabledReminderPreference() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com", true, false, true, "EMAIL")));

        var recipient = lookup.findReminderRecipient(CUSTOMER_ID)
                .orElseThrow();

        org.junit.jupiter.api.Assertions.assertEquals(
                Boolean.FALSE, recipient.remindersEnabled());
    }

    @Test
    void rejectsMissingReminderPreference() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com", true, null, true, "EMAIL")));

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> lookup.findReminderRecipient(CUSTOMER_ID));
    }

    @Test
    void rejectsMissingEventChangesPreference() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com", true, true, null, "EMAIL")));

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> lookup.findRecipient(CUSTOMER_ID));
    }

    private static CustomerClient clientReturning(CustomerRecipientResponse response) {
        return new CustomerClient() {
            @Override
            public CustomerRecipientResponse findRecipient(UUID customerId) {
                assertThat(customerId).isEqualTo(CUSTOMER_ID);
                return response;
            }
        };
    }

    private static CustomerClient clientThrowing(FeignException failure) {
        return new CustomerClient() {
            @Override
            public CustomerRecipientResponse findRecipient(UUID customerId) {
                throw failure;
            }
        };
    }

    private static FeignException.NotFound notFound() {
        return new FeignException.NotFound("customer not found", request(), null, Map.of());
    }

    private static FeignException.ServiceUnavailable serviceUnavailable() {
        return new FeignException.ServiceUnavailable("customer-service down", request(), null, Map.of());
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET,
                "/api/v1/internal/customers/" + CUSTOMER_ID + "/notification-recipient",
                Map.of(), null, StandardCharsets.UTF_8, null);
    }

    @Test
    void mapsTelegramConfirmationChannel() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com",
                        true, true, true, "TELEGRAM"
                ))
        );

        var recipient = lookup.findByCustomerId(CUSTOMER_ID)
                .orElseThrow();

        assertThat(recipient.notificationChannel())
                .isEqualTo(NotificationChannel.TELEGRAM);
    }

    @Test
    void mapsTelegramReminderChannel() {
        var lookup = new CustomerRecipientLookup(
                clientReturning(new CustomerRecipientResponse(
                        "customer@example.com",
                        true, true, true, "TELEGRAM"
                ))
        );

        var recipient = lookup.findReminderRecipient(CUSTOMER_ID)
                .orElseThrow();

        assertThat(recipient.notificationChannel())
                .isEqualTo(NotificationChannel.TELEGRAM);
    }

    @Test
    void rejectsMissingOrUnsupportedNotificationChannel() {
        for (String channel : new String[]{null, "", "SMS", "email"}) {
            var lookup = new CustomerRecipientLookup(
                    clientReturning(new CustomerRecipientResponse(
                            "customer@example.com",
                            true, true, true, channel
                    ))
            );

            assertThatThrownBy(() -> lookup.findRecipient(CUSTOMER_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("channel");
        }
    }

}
