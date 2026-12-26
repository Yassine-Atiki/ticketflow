package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.EligibilityResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.repos.ClosureRequestRepo;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Eligible: the Keycloak subject is linked to a profile with no pending closure request. */
@Service
public class EligibilityService {

    private final CustomerIdentityRepo identities;
    private final ClosureRequestRepo closureRequests;

    public EligibilityService(CustomerIdentityRepo identities, ClosureRequestRepo closureRequests) {
        this.identities = identities;
        this.closureRequests = closureRequests;
    }

    @Transactional(readOnly = true)
    public EligibilityResponse check(UUID customerId) {
        Customer customer = identities.findCustomerBySubject(customerId.toString())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
        return new EligibilityResponse(customerId, !closureRequests.existsByCustomerId(customer.getId()));
    }
}
