package com.ticketflow.notificationservice;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Candidate provider adapter; retries must stay inside the provider's idempotency window. */
final class ResendEmailSender implements BookingConfirmationDelivery.EmailSender {
    private final RestClient client;
    private final String apiKey;
    private final String from;

    ResendEmailSender(RestClient client, String apiKey, String from) {
        if (apiKey == null || apiKey.isBlank() || from == null || from.isBlank()) {
            throw new IllegalArgumentException("Email provider configuration is incomplete");
        }
        this.client = client;
        this.apiKey = apiKey;
        this.from = from;
    }

    @Override
    public void send(UUID eventId, BookingConfirmationEmailPreparer.ConfirmationEmail email) {
        try {
            var response = client.post().uri("/emails")
                    .headers(headers -> headers.setBearerAuth(apiKey))
                    .header("Idempotency-Key", "booking-confirmed/" + eventId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("from", from, "to", List.of(email.to()), "subject", email.subject(), "text", email.body()))
                    .retrieve().body(EmailReceipt.class);
            if (response == null || response.id() == null || response.id().isBlank()) {
                throw new IllegalStateException("Email provider did not return an acceptance identifier");
            }
        } catch (RestClientException failure) {
            // Do not expose provider response bodies, recipient addresses or credentials in errors.
            throw new IllegalStateException("Email provider request failed");
        }
    }

    record EmailReceipt(String id) {}
}
