package com.ticketflow.paymentservice.controllers;

import com.ticketflow.paymentservice.dto.PaymentRequest;
import com.ticketflow.paymentservice.dto.PaymentResponse;
import com.ticketflow.paymentservice.dto.RefundRequest;
import com.ticketflow.paymentservice.dto.SimulatePaymentRequest;
import com.ticketflow.paymentservice.service.PaymentService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<PaymentResponse> create(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PaymentRequest request) {
        var created = service.initiate(
                customerId(authentication),
                request.bookingId(),
                request.provider(),
                idempotencyKey,
                payerName(authentication));
        PaymentResponse body = PaymentResponse.from(created);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(body.id()).toUri();
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping
    List<PaymentResponse> list(Authentication authentication) {
        return service.listVisible(customerId(authentication), isAdmin(authentication))
                .stream().map(PaymentResponse::from).toList();
    }

    @GetMapping("/booking/{bookingId}")
    List<PaymentResponse> byBooking(Authentication authentication, @PathVariable UUID bookingId) {
        return service.byBookingVisible(bookingId, customerId(authentication), isAdmin(authentication))
                .stream().map(PaymentResponse::from).toList();
    }

    @GetMapping("/{id}")
    PaymentResponse get(Authentication authentication, @PathVariable UUID id) {
        return PaymentResponse.from(service.getOwned(id, customerId(authentication), isAdmin(authentication)));
    }

    @PostMapping("/{id}/simulate")
    PaymentResponse simulate(
            Authentication authentication,
            @PathVariable UUID id,
            @Valid @RequestBody SimulatePaymentRequest request) {
        return PaymentResponse.from(service.simulate(
                id, customerId(authentication), isAdmin(authentication), request.outcome()));
    }

    @PostMapping("/{id}/cancel")
    PaymentResponse cancel(Authentication authentication, @PathVariable UUID id) {
        return PaymentResponse.from(service.cancel(id, customerId(authentication), isAdmin(authentication)));
    }

    @PostMapping("/{id}/refund")
    PaymentResponse refund(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody(required = false) RefundRequest request) {
        return PaymentResponse.from(service.refund(
                id,
                customerId(authentication),
                isAdmin(authentication),
                request == null ? null : request.amount(),
                idempotencyKey));
    }

    private static UUID customerId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
    }

    private static String payerName(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken token) {
            Jwt jwt = token.getToken();
            String preferred = jwt.getClaimAsString("preferred_username");
            if (preferred != null && !preferred.isBlank()) {
                return preferred;
            }
        }
        return "Customer";
    }
}
