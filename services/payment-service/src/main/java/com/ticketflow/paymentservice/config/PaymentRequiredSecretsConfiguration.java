package com.ticketflow.paymentservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runtime secrets must come from the environment. Empty values are rejected
 * instead of falling back to a development default.
 */
@Configuration
@ConditionalOnProperty(name = "spring.cloud.config.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentRequiredSecretsConfiguration {

    @Bean
    ApplicationRunner paymentRequiredSecrets(
            @Value("${spring.datasource.password:}") String databasePassword,
            @Value("${spring.security.oauth2.client.registration.payment-m2m.client-secret:}") String m2mSecret,
            @Value("${payment.booking.m2m.enabled:true}") boolean m2mEnabled) {
        return args -> {
            if (databasePassword == null || databasePassword.isBlank()) {
                throw new IllegalStateException("PAYMENT_DB_PASSWORD is required");
            }
            if (m2mEnabled && (m2mSecret == null || m2mSecret.isBlank())) {
                throw new IllegalStateException("PAYMENT_M2M_CLIENT_SECRET is required");
            }
        };
    }
}
