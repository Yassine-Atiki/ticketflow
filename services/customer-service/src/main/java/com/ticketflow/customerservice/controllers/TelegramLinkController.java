package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.TelegramLinkCodeResponse;
import com.ticketflow.customerservice.service.TelegramLinkService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** CUSTOMER role (SecurityConfig, /api/customers/me/**). */
@RestController
public class TelegramLinkController {

    private static final String PATH = "/api/customers/me/telegram-link-code";

    private final TelegramLinkService service;

    public TelegramLinkController(TelegramLinkService service) {
        this.service = service;
    }

    @PostMapping(PATH)
    TelegramLinkCodeResponse issue(@AuthenticationPrincipal Jwt jwt) {
        return service.issue(jwt.getSubject());
    }

    @DeleteMapping(PATH)
    ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt) {
        service.revoke(jwt.getSubject());
        return ResponseEntity.noContent().build();
    }
}
