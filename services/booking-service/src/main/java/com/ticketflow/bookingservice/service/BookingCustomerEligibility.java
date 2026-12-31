package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.client.CustomerEligibilityClient;
import feign.FeignException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class BookingCustomerEligibility {

    private final CustomerEligibilityClient client;

    public BookingCustomerEligibility(
            CustomerEligibilityClient client
    ) {
        this.client = client;
    }

    public void requireEligible(UUID customerId) {

        CustomerEligibilityClient.EligibilityResponse response;

        try {
            response = client.checkEligibility(customerId);

        } catch (OAuth2AuthorizationException exception) {

            throw authenticationFailure();

        } catch (FeignException exception) {

            if (exception.status() == 404) {
                throw new BookingCreationRules.Violation(
                        "CUSTOMER_NOT_FOUND",
                        "Aucun profil Customer ne correspond à cet utilisateur."
                );
            }

            if (exception.status() == 401
                    || exception.status() == 403) {

                throw authenticationFailure();
            }

            throw unavailable();
        }

        if (response == null
                || !customerId.equals(response.customerId())
                || response.eligible() == null) {

            throw unavailable();
        }

        if (!response.eligible()) {

            throw new BookingCreationRules.Violation(
                    "CUSTOMER_NOT_ELIGIBLE",
                    "Le client n'est pas éligible à la réservation."
            );
        }
    }

    private BookingCreationRules.Violation authenticationFailure() {

        return new BookingCreationRules.Violation(
                "CUSTOMER_AUTHENTICATION_FAILED",
                "L'authentification auprès de Customer Service a échoué."
        );
    }

    private BookingCreationRules.Violation unavailable() {

        return new BookingCreationRules.Violation(
                "DEPENDENCY_UNAVAILABLE",
                "Customer Service est indisponible ou a renvoyé une réponse invalide."
        );
    }
}