package com.ticketflow.ticketservice.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

public record TicketVerification(boolean recognized, String status,
                                 @JsonInclude(JsonInclude.Include.ALWAYS) UUID ticketId) {
}
