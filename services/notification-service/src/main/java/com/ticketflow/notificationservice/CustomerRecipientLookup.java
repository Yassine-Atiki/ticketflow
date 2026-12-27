package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerClient;
import com.ticketflow.notificationservice.dto.CustomerRecipientResponse;
import feign.FeignException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "notification.customer.enabled",
        havingValue = "true"
)
public class CustomerRecipientLookup
        implements BookingConfirmationEmailPreparer.RecipientLookup {

    private final CustomerClient customerClient;

    public CustomerRecipientLookup(CustomerClient customerClient) {
        this.customerClient = customerClient;
    }

    Optional<CustomerRecipientResponse> findRecipient(UUID customerId) {

        CustomerRecipientResponse response;

        try {
            response = customerClient.findRecipient(customerId);
        } catch (FeignException.NotFound notFound) {
            return Optional.empty();
        } catch (FeignException otherFailure) {
            throw new IllegalStateException(
                    "Customer recipient lookup failed"
            );
        }

        if (response == null
                || response.bookingConfirmationEnabled() == null
                || response.remindersEnabled() == null
                || response.eventChangesEnabled() == null) {

            throw new IllegalStateException(
                    "Customer recipient response is incomplete"
            );
        }

        NotificationChannel channel =
                NotificationChannel.fromContract(
                        response.notificationChannel()
                );

        if (channel == NotificationChannel.EMAIL
                && (response.email() == null
                    || response.email().isBlank())) {

            throw new IllegalStateException(
                    "Customer recipient response is incomplete"
            );
        }

        return Optional.of(response);
    }

    @Override
    public Optional<BookingConfirmationEmailPreparer.Recipient> findByCustomerId(
            UUID customerId
    ) {
        return findRecipient(customerId)
                .map(response ->
                        new BookingConfirmationEmailPreparer.Recipient(
                                response.email(),
                                response.bookingConfirmationEnabled(),
                                NotificationChannel.fromContract(
                                        response.notificationChannel()
                                )
                        ));
    }

    public Optional<EventReminderContextLookup.Recipient> findReminderRecipient(
            UUID customerId
    ) {
        return findRecipient(customerId)
                .map(response ->
                        new EventReminderContextLookup.Recipient(
                                response.email(),
                                response.remindersEnabled(),
                                NotificationChannel.fromContract(
                                        response.notificationChannel()
                                )
                        ));
    }
}
