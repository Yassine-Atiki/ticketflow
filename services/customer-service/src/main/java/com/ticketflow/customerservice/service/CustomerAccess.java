package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.exceptions.CustomerAccessDeniedException;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Checks that the JWT subject owns the requested customer. */
@Component
public class CustomerAccess {

    private final CustomerIdentityRepo identities;

    public CustomerAccess(CustomerIdentityRepo identities) {
        this.identities = identities;
    }

    @Transactional(readOnly = true)
    public void checkOwner(Long customerId, Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null || !identities.isLinked(subject, customerId)) {
            throw new CustomerAccessDeniedException();
        }
    }
}