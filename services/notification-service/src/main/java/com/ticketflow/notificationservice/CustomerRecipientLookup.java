package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import feign.FeignException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Authorized adapter over the Customer Service contract. A 404 means the customer is unknown:
 * the confirmation request is then permanently skipped. Any other HTTP failure (5xx, timeout,
 * connectivity) is reported as a retryable error so the delivery policy bounds the attempts.
 * Messages deliberately never embed provider or Customer Service response bodies.
 */
@Component
@ConditionalOnProperty(name = "notification.customer.enabled", havingValue = "true")
public class CustomerRecipientLookup
        implements BookingConfirmationEmailPreparer.RecipientLookup {

    private final CustomerClient customerClient;

    public CustomerRecipientLookup(CustomerClient customerClient) {
        this.customerClient = customerClient;
    }

    @Override
    public Optional<BookingConfirmationEmailPreparer.Recipient> findByCustomerId(UUID customerId) {
        CustomerRecipientResponse response;
        try {
            response = customerClient.findRecipient(customerId);
        } catch (FeignException.NotFound notFound) {
            return Optional.empty();
        } catch (FeignException otherFailure) {
            throw new IllegalStateException("Customer recipient lookup failed");
        }
        if (response == null || response.email() == null || response.email().isBlank()
                || response.bookingConfirmationEnabled() == null) {
            throw new IllegalStateException("Customer recipient response is incomplete");
        }
        return Optional.of(new BookingConfirmationEmailPreparer.Recipient(
                response.email(),
                response.bookingConfirmationEnabled()
        ));
    }
}
