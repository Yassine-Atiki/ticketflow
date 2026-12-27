package com.ticketflow.customerservice.dto;

import java.time.Instant;

public record PendingClosureResponse(Long requestId, Long customerId, String email, Instant requestedAt) {
}
