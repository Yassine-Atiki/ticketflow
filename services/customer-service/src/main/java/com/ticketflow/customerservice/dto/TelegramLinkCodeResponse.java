package com.ticketflow.customerservice.dto;

import java.time.Instant;

public record TelegramLinkCodeResponse(String code, Instant expiresAt) {
}
