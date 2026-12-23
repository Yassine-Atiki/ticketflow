package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.CustomerEligibilityClient;
import com.ticketflow.bookingservice.client.CustomerEligibilityClient.EligibilityResponse;
import feign.FeignException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingCustomerEligibilityTest {

    private final UUID customerId = UUID.randomUUID();

    private final CustomerEligibilityClient client =
            mock(CustomerEligibilityClient.class);

    private final BookingCustomerEligibility eligibility =
            new BookingCustomerEligibility(client);

    @Test
    void accepteUnClientEligible() {

        when(client.checkEligibility(customerId))
                .thenReturn(new EligibilityResponse(customerId, true));

        assertDoesNotThrow(
                () -> eligibility.requireEligible(customerId)
        );

        verify(client).checkEligibility(customerId);
    }

    @Test
    void refuseUnClientNonEligible() {

        when(client.checkEligibility(customerId))
                .thenReturn(new EligibilityResponse(customerId, false));

        assertError("CUSTOMER_NOT_ELIGIBLE");
    }

    @Test
    void refuseUnClientIntrouvable() {

        simulateHttpError(404);

        assertError("CUSTOMER_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void distingueLesErreursAuthentification(int status) {

        simulateHttpError(status);

        assertError("CUSTOMER_AUTHENTICATION_FAILED");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 500, 503, -1})
    void refuseUneDependanceIndisponible(int status) {

        simulateHttpError(status);

        assertError("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void refuseUnEchecObtentionDuJetonM2M() {

        when(client.checkEligibility(customerId))
                .thenThrow(new OAuth2AuthorizationException(
                        new OAuth2Error("invalid_client")
                ));

        assertError("CUSTOMER_AUTHENTICATION_FAILED");
    }

    @Test
    void refuseUneReponseVide() {

        when(client.checkEligibility(customerId))
                .thenReturn(null);

        assertError("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void refuseUnStatutEligibleAbsent() {

        when(client.checkEligibility(customerId))
                .thenReturn(new EligibilityResponse(customerId, null));

        assertError("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void refuseUnIdentifiantDifferent() {

        when(client.checkEligibility(customerId))
                .thenReturn(new EligibilityResponse(
                        UUID.randomUUID(), true
                ));

        assertError("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void refuseUnIdentifiantAbsent() {

        when(client.checkEligibility(customerId))
                .thenReturn(new EligibilityResponse(null, true));

        assertError("DEPENDENCY_UNAVAILABLE");
    }

    private void simulateHttpError(int status) {

        FeignException exception = mock(FeignException.class);

        when(exception.status()).thenReturn(status);

        when(client.checkEligibility(customerId))
                .thenThrow(exception);
    }

    private void assertError(String expectedCode) {

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> eligibility.requireEligible(customerId)
        );

        assertEquals(expectedCode, error.code());
    }
}