package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.ClosureRequestResponse;
import com.ticketflow.customerservice.dto.PendingClosureResponse;
import com.ticketflow.customerservice.service.AuditLog;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.RequestParam;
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
    private final AuditLog audit;

    public ClosureRequestController(ClosureRequestService service, AuditLog audit) {
        this.audit = audit;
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

    @PostMapping("/api/customers/closure-requests/{requestId}/process")
    ResponseEntity<Void> process(@PathVariable Long requestId) {
        Long customerId = service.process(requestId);
        audit.admin("CLOSURE_REQUEST_PROCESS", customerId);
        return ResponseEntity.noContent().build();
    }

    // ADMIN only (SecurityConfig)
    @GetMapping("/api/customers/closure-requests")
    ResponseEntity<List<PendingClosureResponse>> pending(@RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "20") int size) {
        Page<PendingClosureResponse> found = service.pending(Paging.of(page, size, "requestedAt", "id"));
        List<PendingClosureResponse> pending = found.getContent();
        audit.admin("CLOSURE_REQUEST_LIST", "closure-requests");
        return Paging.response(found, pending);
    }
}
