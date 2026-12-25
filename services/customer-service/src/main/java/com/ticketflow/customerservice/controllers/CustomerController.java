package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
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

    public CustomerController(CustomerService service, CustomerAccess access,
                              CurrentCustomerService currentCustomer) {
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
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    // owner or ADMIN
    @GetMapping("/{id}")
    CustomerResponse get(@PathVariable Long id, Authentication authentication) {
        access.checkOwnerOrAdmin(id, authentication);
        return CustomerResponse.from(service.get(id));
    }

    // ADMIN only (SecurityConfig)
    @GetMapping
    List<CustomerResponse> list() {
        return service.list().stream().map(CustomerResponse::from).toList();
    }

    // owner or ADMIN
    @PutMapping("/{id}")
    CustomerResponse update(@PathVariable Long id, @Valid @RequestBody CustomerRequest request,
                            Authentication authentication) {
        access.checkOwnerOrAdmin(id, authentication);
        return CustomerResponse.from(service.update(id, request));
    }

    // ADMIN only (SecurityConfig): refused before the service is called
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
