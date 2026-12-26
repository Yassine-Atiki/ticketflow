package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.NotificationRecipientResponse;
import com.ticketflow.customerservice.dto.PreferencesResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerPreferencesRepo;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Email address and choices of a customer, for Notification Service. */
@Service
@Transactional(readOnly = true)
public class NotificationRecipientService {

    private final CustomerIdentityRepo identities;
    private final CustomerPreferencesRepo preferences;

    public NotificationRecipientService(CustomerIdentityRepo identities,
                                        CustomerPreferencesRepo preferences) {
        this.identities = identities;
        this.preferences = preferences;
    }

    public NotificationRecipientResponse find(UUID subject) {
        Customer customer = identities.findCustomerBySubject(subject.toString())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown customer"));
        PreferencesResponse choices = preferences.findByCustomerId(customer.getId())
                .map(PreferencesResponse::from)
                .orElseGet(() -> PreferencesResponse.defaults(customer.getId()));
        return new NotificationRecipientResponse(customer.getEmail(), choices.notificationChannel(),
                choices.bookingConfirmationEnabled(), choices.remindersEnabled(),
                choices.eventChangesEnabled());
    }
}
