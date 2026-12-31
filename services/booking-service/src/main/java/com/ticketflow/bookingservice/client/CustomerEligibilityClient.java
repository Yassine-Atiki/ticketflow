package com.ticketflow.bookingservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(
        name = "customer-service",
        contextId = "customerEligibilityClient",
        configuration = CustomerFeignOAuth2Config.class
)
public interface CustomerEligibilityClient {

    @GetMapping("/api/v1/internal/customers/{customerId}/eligibility")
    EligibilityResponse checkEligibility(
            @PathVariable("customerId") UUID customerId
    );

    record EligibilityResponse(
            UUID customerId,
            Boolean eligible
    ) {}
}