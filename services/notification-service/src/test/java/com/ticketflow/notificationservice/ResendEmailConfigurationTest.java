package com.ticketflow.notificationservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ResendEmailConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ResendEmailConfiguration.class);

    @Test
    void providerIsNotActivatedByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(BookingConfirmationDelivery.EmailSender.class));
    }

    @Test
    void explicitProviderSelectionCreatesTheConfiguredAdapterWithoutSending() {
        runner.withPropertyValues("notification.email.provider=resend", "NOTIFICATION_RESEND_API_KEY=test-key",
                        "NOTIFICATION_EMAIL_FROM=ticketflow@example.test")
                .run(context -> assertThat(context).hasSingleBean(BookingConfirmationDelivery.EmailSender.class));
    }

    @Test
    void refusesAnIncompleteProviderConfiguration() {
        runner.withPropertyValues("notification.email.provider=resend", "NOTIFICATION_RESEND_API_KEY=",
                        "NOTIFICATION_EMAIL_FROM=ticketflow@example.test")
                .run(context -> assertThat(context).hasFailed());
    }
}
