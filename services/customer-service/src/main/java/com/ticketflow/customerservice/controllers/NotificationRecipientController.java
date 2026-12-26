package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.NotificationRecipientResponse;
import com.ticketflow.customerservice.service.NotificationRecipientService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Internal endpoint: Notification Service only (SecurityConfig). */
@RestController
public class NotificationRecipientController {

    private final NotificationRecipientService service;

    public NotificationRecipientController(NotificationRecipientService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/internal/customers/{customerId}/notification-recipient")
    NotificationRecipientResponse recipient(@PathVariable UUID customerId) {
        return service.find(customerId);
    }
}
