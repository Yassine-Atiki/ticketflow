package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.CustomerEligibilityClient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(
        named = "BOOKING_CUSTOMER_LIVE",
        matches = "true"
)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.cloud.config.enabled=false",
                "eureka.client.enabled=false",
                "spring.kafka.bootstrap-servers=127.0.0.1:1",
                "spring.kafka.listener.auto-startup=false",
                "booking.payment-listener.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:booking_customer_live;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.flyway.enabled=false"
        }
)
class BookingCustomerEligibilityLiveTest {

    @Autowired
    private CustomerEligibilityClient client;

    @Autowired
    private BookingCustomerEligibility eligibility;

    @DynamicPropertySource
    static void configureLiveIntegration(
            DynamicPropertyRegistry registry
    ) {
        registry.add(
                "spring.cloud.openfeign.client.config.customerEligibilityClient.url",
                () -> "http://localhost:8081"
        );

        String registration =
                "spring.security.oauth2.client.registration.booking-customer-m2m.";

        registry.add(
                registration + "client-id",
                () -> "booking-service-m2m"
        );

        registry.add(
                registration + "client-secret",
                () -> requiredEnv("BOOKING_CUSTOMER_LIVE_CLIENT_SECRET")
        );

        registry.add(
                registration + "client-authentication-method",
                () -> "client_secret_basic"
        );

        registry.add(
                registration + "authorization-grant-type",
                () -> "client_credentials"
        );

        registry.add(
                registration + "scope",
                () -> "customer-api,roles"
        );

        registry.add(
                registration + "provider",
                () -> "customer-live"
        );

        registry.add(
                "spring.security.oauth2.client.provider.customer-live.token-uri",
                () -> "http://localhost:8180/realms/ticketflow/protocol/openid-connect/token"
        );
    }

    @Test
    void existingCustomerIsEligible() {

        UUID customerId = UUID.fromString(
                requiredEnv("BOOKING_CUSTOMER_LIVE_ID")
        );

        var response = client.checkEligibility(customerId);

        assertNotNull(response);
        assertEquals(customerId, response.customerId());
        assertEquals(Boolean.TRUE, response.eligible());

        assertDoesNotThrow(
                () -> eligibility.requireEligible(customerId)
        );

        System.out.println(
                "SUCCESS: real Customer eligibility validated"
        );
    }

    @Test
    void unknownCustomerIsRejected() {

        UUID unknownId = UUID.randomUUID();

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> eligibility.requireEligible(unknownId)
        );

        assertEquals(
                "CUSTOMER_NOT_FOUND",
                error.code()
        );

        System.out.println(
                "SUCCESS: real Customer 404 correctly mapped"
        );
    }

    private static String requiredEnv(String name) {

        String value = System.getenv(name);

        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Missing environment variable: " + name
            );
        }

        return value;
    }
}