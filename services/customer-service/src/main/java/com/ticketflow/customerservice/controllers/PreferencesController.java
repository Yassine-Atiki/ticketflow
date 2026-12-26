package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.PreferencesRequest;
import com.ticketflow.customerservice.dto.PreferencesResponse;
import com.ticketflow.customerservice.service.CustomerAccess;
import com.ticketflow.customerservice.service.PreferencesService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customers/{id}/preferences")
public class PreferencesController {

    private final PreferencesService service;
    private final CustomerAccess access;

    public PreferencesController(PreferencesService service, CustomerAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    PreferencesResponse get(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        access.checkOwner(id, jwt);
        return service.get(id);
    }

    @PutMapping
    PreferencesResponse put(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt,
                            @Valid @RequestBody PreferencesRequest request) {
        access.checkOwner(id, jwt);
        return service.put(id, request);
    }
}