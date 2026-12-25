package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.ClosureRequestResponse;
import com.ticketflow.customerservice.dto.PendingClosureResponse;
import com.ticketflow.customerservice.service.ClosureRequestService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClosureRequestController {

    private static final String MINE = "/api/customers/me/closure-request";

    private final ClosureRequestService service;

    public ClosureRequestController(ClosureRequestService service) {
        this.service = service;
    }

    // CUSTOMER role (SecurityConfig)
    @PutMapping(MINE)
    ClosureRequestResponse request(@AuthenticationPrincipal Jwt jwt) {
        return service.request(jwt.getSubject());
    }

    @GetMapping(MINE)
    ClosureRequestResponse get(@AuthenticationPrincipal Jwt jwt) {
        return service.get(jwt.getSubject());
    }

    @DeleteMapping(MINE)
    ResponseEntity<Void> cancel(@AuthenticationPrincipal Jwt jwt) {
        service.cancel(jwt.getSubject());
        return ResponseEntity.noContent().build();
    }

    // ADMIN only (SecurityConfig)
    @GetMapping("/api/customers/closure-requests")
    List<PendingClosureResponse> pending() {
        return service.pending();
    }
}
