package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.service.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.RequestParam;
import com.ticketflow.customerservice.service.CurrentCustomerService;
import com.ticketflow.customerservice.service.CustomerAccess;
import com.ticketflow.customerservice.service.CustomerService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {

    private final CustomerService service;
    private final CustomerAccess access;
    private final CurrentCustomerService currentCustomer;
    private final AuditLog audit;

    public CustomerController(CustomerService service, CustomerAccess access,
                              CurrentCustomerService currentCustomer, AuditLog audit) {
        this.audit = audit;
        this.service = service;
        this.access = access;
        this.currentCustomer = currentCustomer;
    }

    // CUSTOMER role (SecurityConfig): read only
    @GetMapping("/me")
    CustomerResponse me(@AuthenticationPrincipal Jwt jwt) {
        return currentCustomer.get(jwt);
    }

    // CUSTOMER role (SecurityConfig): idempotent, creates or links the profile
    @PutMapping("/me")
    CustomerResponse initializeMe(@AuthenticationPrincipal Jwt jwt) {
        return currentCustomer.initialize(jwt);
    }

    // ADMIN only (SecurityConfig)
    @PostMapping
    ResponseEntity<CustomerResponse> create(@Valid @RequestBody CustomerRequest request) {
        CustomerResponse created = CustomerResponse.from(service.create(request));
        audit.admin("CUSTOMER_CREATE", created.id());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    // owner or ADMIN
    @GetMapping("/{id}")
    CustomerResponse get(@PathVariable Long id, Authentication authentication) {
        access.checkOwnerOrAdmin(id, authentication);
        CustomerResponse found = CustomerResponse.from(service.get(id));
        audit.admin("CUSTOMER_READ", id);
        return found;
    }

    // ADMIN only (SecurityConfig)
    @GetMapping
    ResponseEntity<List<CustomerResponse>> list(@RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        Page<Customer> found = service.list(Paging.of(page, size, "id"));
        List<CustomerResponse> all = found.map(CustomerResponse::from).getContent();
        audit.admin("CUSTOMER_LIST", "customers");
        return Paging.response(found, all);
    }

    // owner or ADMIN
    @PutMapping("/{id}")
    CustomerResponse update(@PathVariable Long id, @Valid @RequestBody CustomerRequest request,
                            Authentication authentication) {
        access.checkOwnerOrAdmin(id, authentication);
        CustomerResponse updated = CustomerResponse.from(service.update(id, request));
        audit.admin("CUSTOMER_UPDATE", id);
        return updated;
    }

    // ADMIN only (SecurityConfig): refused before the service is called
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        audit.admin("CUSTOMER_DELETE", id);
        return ResponseEntity.noContent().build();
    }
}
