package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.exceptions.CustomerNotFoundException;
import com.ticketflow.customerservice.exceptions.DuplicateEmailException;
import com.ticketflow.customerservice.repos.ClosureRequestRepo;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerRepo;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class CustomerService {

    private final CustomerRepo repo;
    private final CustomerIdentityRepo identities;
    private final DeletedAccounts deletedAccounts;
    private final ClosureRequestRepo closureRequests;

    public CustomerService(CustomerRepo repo, CustomerIdentityRepo identities,
                           DeletedAccounts deletedAccounts, ClosureRequestRepo closureRequests) {
        this.closureRequests = closureRequests;
        this.repo = repo;
        this.identities = identities;
        this.deletedAccounts = deletedAccounts;
    }

    public Customer create(CustomerRequest request) {
        String email = normalize(request.email());
        if (repo.existsByEmail(email)) {
            throw new DuplicateEmailException(email);
        }
        deletedAccounts.forget(email);
        return repo.save(new Customer(
                request.firstName(), request.lastName(), email, request.phone()));
    }

    @Transactional(readOnly = true)
    public Customer get(Long id) {
        return repo.findById(id).orElseThrow(() -> new CustomerNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<Customer> list(org.springframework.data.domain.Pageable pageable) {
        return repo.findAll(pageable);
    }

    public Customer update(Long id, CustomerRequest request) {
        // Row lock first: the checks below see the latest committed state.
        Customer customer = repo.findByIdForUpdate(id)
                .orElseThrow(() -> new CustomerNotFoundException(id));
        String email = normalize(request.email());
        if (!customer.getEmail().equals(email)) {
            if (identities.isCustomerLinked(id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The email of a linked profile is managed by Keycloak");
            }
            if (repo.existsByEmail(email)) {
                throw new DuplicateEmailException(email);
            }
        }
        customer.update(request.firstName(), request.lastName(), email, request.phone());
        return customer;
    }

    public void delete(Long id) {
        // Same row lock as the linking: the subject read below cannot change before commit.
        Customer customer = repo.findByIdForUpdate(id)
                .orElseThrow(() -> new CustomerNotFoundException(id));
        // Checked under the lock that a new closure request also takes.
        if (closureRequests.existsByCustomerId(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A closure request is pending: the account cannot be deleted");
        }
        deletedAccounts.remember(customer.getEmail(), identities.findSubjectByCustomerId(id));
        repo.delete(customer);
    }

    private String normalize(String email) {
        return email.trim().toLowerCase();
    }
}
