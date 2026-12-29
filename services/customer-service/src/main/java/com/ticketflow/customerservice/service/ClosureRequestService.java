package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.ClosureRequestResponse;
import com.ticketflow.customerservice.dto.PendingClosureResponse;
import com.ticketflow.customerservice.entities.ClosureRequest;
import com.ticketflow.customerservice.entities.Customer;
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
public class ClosureRequestService {

    private final ClosureRequestRepo requests;
    private final CustomerIdentityRepo identities;
    private final CustomerRepo customers;

    public ClosureRequestService(ClosureRequestRepo requests, CustomerIdentityRepo identities,
                                 CustomerRepo customers) {
        this.requests = requests;
        this.identities = identities;
        this.customers = customers;
    }

    /** Idempotent: a second call keeps the first request date. */
    public ClosureRequestResponse request(String subject) {
        Customer customer = lockedCustomer(subject);
        ClosureRequest request = requests.findByCustomerId(customer.getId())
                .orElseGet(() -> requests.save(new ClosureRequest(customer)));
        return new ClosureRequestResponse(request.getRequestedAt());
    }

    @Transactional(readOnly = true)
    public ClosureRequestResponse get(String subject) {
        Long id = identities.findCustomerIdBySubject(subject).orElseThrow(() -> notFound("Profile not initialized"));
        return requests.findByCustomerId(id)
                .map(r -> new ClosureRequestResponse(r.getRequestedAt()))
                .orElseThrow(() -> notFound("No closure request"));
    }

    public void cancel(String subject) {
        requests.findByCustomerId(lockedCustomer(subject).getId()).ifPresent(requests::delete);
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<PendingClosureResponse> pending(org.springframework.data.domain.Pageable pageable) {
        return requests.findAllWithCustomer(pageable)
                .map(r -> new PendingClosureResponse(r.getId(), r.getCustomer().getId(),
                        r.getCustomer().getEmail(), r.getRequestedAt()))
                ;
    }

    /**
     * Destructive processing is disabled until retention and booking rules are validated:
     * nothing is deleted and the request is kept.
     */
    @Transactional(readOnly = true)
    public void process(Long requestId) {
        if (!requests.existsById(requestId)) {
            throw conflict("Closure request is no longer pending");
        }
        throw conflict("Closure processing is disabled until retention rules are validated");
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    // Same row lock as the deletion and the profile update.
    private Customer lockedCustomer(String subject) {
        return identities.findCustomerIdBySubject(subject)
                .flatMap(customers::findByIdForUpdate)
                .orElseThrow(() -> notFound("Profile not initialized"));
    }

    private static ResponseStatusException notFound(String reason) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
    }
}
