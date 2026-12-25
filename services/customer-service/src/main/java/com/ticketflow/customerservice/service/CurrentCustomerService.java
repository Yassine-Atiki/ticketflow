package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.exceptions.AccountLinkConflictException;
import com.ticketflow.customerservice.exceptions.IncompleteTokenException;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerRepo;
import java.util.Locale;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Profile of the connected user: read by JWT subject, initialized (linked or created) on PUT. */
@Service
public class CurrentCustomerService {

    private final CustomerRepo customers;
    private final CustomerIdentityRepo identities;
    private final DeletedAccounts deletedAccounts;
    private final TransactionTemplate transaction;

    public CurrentCustomerService(CustomerRepo customers, CustomerIdentityRepo identities,
                                  DeletedAccounts deletedAccounts,
                                  PlatformTransactionManager transactionManager) {
        this.customers = customers;
        this.identities = identities;
        this.deletedAccounts = deletedAccounts;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Read only: never creates or links anything. */
    public CustomerResponse get(Jwt jwt) {
        return transaction.execute(status -> identities.findCustomerBySubject(jwt.getSubject())
                .map(CustomerResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Profile not initialized")));
    }

    /** Idempotent: returns the linked profile, otherwise links or creates it. */
    public CustomerResponse initialize(Jwt jwt) {
        try {
            return transaction.execute(status -> resolve(jwt));
        } catch (DataIntegrityViolationException | AccountLinkConflictException firstFailure) {
            // A concurrent first call may have committed the same subject or email between
            // our reads and writes. A new transaction sees it; a real conflict fails again.
            return transaction.execute(status -> resolve(jwt));
        }
    }

    private CustomerResponse resolve(Jwt jwt) {
        // Required on every PUT, even when the profile already exists.
        String email = required(jwt, "email").toLowerCase(Locale.ROOT);
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Email must be verified");
        }
        String subject = jwt.getSubject();
        // Only the id first: the customer itself must be read under the row lock.
        Customer customer = identities.findCustomerIdBySubject(subject)
                .flatMap(customers::findByIdForUpdate)
                .map(linked -> synchronizeEmail(linked, email))
                .orElseGet(() -> linkOrCreate(subject, email, jwt));
        return CustomerResponse.from(customer);
    }

    /** Keycloak is the reference for the email of a linked profile. */
    private Customer synchronizeEmail(Customer customer, String email) {
        if (!customer.getEmail().equals(email)) {
            if (customers.existsByEmail(email)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This email is used by another customer");
            }
            customer.update(customer.getFirstName(), customer.getLastName(), email, customer.getPhone());
        }
        return customer;
    }

    private Customer linkOrCreate(String subject, String email, Jwt jwt) {
        // Row lock shared with the deletion and the update.
        Optional<Customer> existing = customers.findByEmailForUpdate(email);
        // Checked after the lock and before any automatic link or creation.
        checkNotDeleted(email, subject);
        Customer customer = existing.map(this::checkNotLinked)
                .orElseGet(() -> create(email, jwt));
        identities.save(new CustomerIdentity(subject, customer));
        return customer;
    }

    private void checkNotDeleted(String email, String subject) {
        if (deletedAccounts.contains(email, subject)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This account was deleted: contact an administrator");
        }
    }

    private Customer create(String email, Jwt jwt) {
        return customers.save(new Customer(
                required(jwt, "given_name"), required(jwt, "family_name"), email, null));
    }

    private Customer checkNotLinked(Customer existing) {
        if (identities.isCustomerLinked(existing.getId())) {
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
