package com.ticketflow.customerservice.dto;

import java.util.UUID;

public record EligibilityResponse(UUID customerId, boolean eligible) {
}
