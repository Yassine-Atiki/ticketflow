package com.ticketflow.customerservice.controllers;

import com.ticketflow.customerservice.dto.EligibilityResponse;
import com.ticketflow.customerservice.service.EligibilityService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Internal endpoint for Booking. Access rule in SecurityConfig. */
@RestController
public class EligibilityController {

    private final EligibilityService service;

    public EligibilityController(EligibilityService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/internal/customers/{customerId}/eligibility")
    EligibilityResponse eligibility(@PathVariable UUID customerId) {
        return service.check(customerId);
    }
}
