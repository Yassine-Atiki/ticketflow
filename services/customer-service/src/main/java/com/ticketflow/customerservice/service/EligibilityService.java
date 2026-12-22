package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.EligibilityResponse;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** First version: a customer is eligible when the Keycloak subject is linked to a profile. */
@Service
public class EligibilityService {

    private final CustomerIdentityRepo identities;

    public EligibilityService(CustomerIdentityRepo identities) {
        this.identities = identities;
    }

    @Transactional(readOnly = true)
    public EligibilityResponse check(UUID customerId) {
        if (identities.findCustomerBySubject(customerId.toString()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found");
        }
        return new EligibilityResponse(customerId, true);
    }
}
