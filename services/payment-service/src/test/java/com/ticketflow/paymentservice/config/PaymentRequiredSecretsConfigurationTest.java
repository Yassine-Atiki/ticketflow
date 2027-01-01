package com.ticketflow.paymentservice.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;

class PaymentRequiredSecretsConfigurationTest {

    private final PaymentRequiredSecretsConfiguration configuration = new PaymentRequiredSecretsConfiguration();

    @Test
    void missingDatabasePasswordFailsExplicitly() {
        ApplicationRunner runner = configuration.paymentRequiredSecrets(" ", "present", true);

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("PAYMENT_DB_PASSWORD is required");
    }

    @Test
    void missingM2mSecretFailsExplicitly() {
        ApplicationRunner runner = configuration.paymentRequiredSecrets("present", "", true);

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("PAYMENT_M2M_CLIENT_SECRET is required");
    }
}
