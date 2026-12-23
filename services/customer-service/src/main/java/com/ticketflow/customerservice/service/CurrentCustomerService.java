package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.exceptions.AccountLinkConflictException;
import com.ticketflow.customerservice.exceptions.IncompleteTokenException;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerRepo;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Profile of the connected user: found by JWT subject, linked or created on the first call. */
@Service
public class CurrentCustomerService {

    private final CustomerRepo customers;
    private final CustomerIdentityRepo identities;
    private final TransactionTemplate transaction;

    public CurrentCustomerService(CustomerRepo customers, CustomerIdentityRepo identities,
                                  PlatformTransactionManager transactionManager) {
        this.customers = customers;
        this.identities = identities;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public CustomerResponse getOrCreate(Jwt jwt) {
        try {
            return transaction.execute(status -> resolve(jwt));
        } catch (DataIntegrityViolationException | AccountLinkConflictException firstFailure) {
            // A concurrent first call may have committed the same subject or email between
            // our reads and writes. A new transaction sees it; a real conflict fails again.
            return transaction.execute(status -> resolve(jwt));
        }
    }

    private CustomerResponse resolve(Jwt jwt) {
        String subject = jwt.getSubject();
        Customer customer = identities.findCustomerBySubject(subject)
                .orElseGet(() -> linkOrCreate(subject, jwt));
        return CustomerResponse.from(customer);
    }

    private Customer linkOrCreate(String subject, Jwt jwt) {
        String email = required(jwt, "email").toLowerCase(Locale.ROOT);
        Customer customer = customers.findByEmail(email)
                .map(existing -> checkLinkable(existing, jwt))
                .orElseGet(() -> customers.save(new Customer(
                        required(jwt, "given_name"), required(jwt, "family_name"), email, null)));
        identities.save(new CustomerIdentity(subject, customer));
        return customer;
    }

    /** An existing profile is only given to a caller who proved ownership of its email. */
    private Customer checkLinkable(Customer existing, Jwt jwt) {
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))
                || identities.isCustomerLinked(existing.getId())) {
            throw new AccountLinkConflictException();
        }
        return existing;
    }

    private static String required(Jwt jwt, String claim) {
        String value = jwt.getClaimAsString(claim);
        if (value == null || value.isBlank()) {
            throw new IncompleteTokenException(claim);
        }
        return value.trim();
    }
}
