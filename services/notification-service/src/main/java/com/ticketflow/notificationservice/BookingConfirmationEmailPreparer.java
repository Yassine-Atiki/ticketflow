package com.ticketflow.notificationservice;

import java.util.Optional;
import java.util.UUID;

public class BookingConfirmationEmailPreparer {

    private final RecipientLookup recipients;

    public BookingConfirmationEmailPreparer(RecipientLookup recipients) {
        this.recipients = recipients;
    }

    public Optional<ConfirmationEmail> prepare(UUID bookingId, UUID customerId) {
        Recipient recipient = recipients.findByCustomerId(customerId)
                .orElseThrow(() -> new UnknownRecipientException("Destinataire de la confirmation introuvable"));

        if (recipient.notificationChannel() == null) {
            throw new IllegalStateException("Notification channel is missing");
        }

        if (recipient.notificationChannel() != NotificationChannel.EMAIL
                || !recipient.bookingConfirmationEnabled()) {
            return Optional.empty();
        }

        if (recipient.email() == null || recipient.email().isBlank()) {
            throw new IllegalStateException("Adresse e-mail du destinataire indisponible");
        }

        return Optional.of(new ConfirmationEmail(
                recipient.email(),
                "Confirmation de votre réservation TicketFlow",
                "Votre réservation %s est confirmée.".formatted(bookingId)
        ));
    }

    @FunctionalInterface
    public interface RecipientLookup {
        Optional<Recipient> findByCustomerId(UUID customerId);
    }

    public record Recipient(String email, boolean bookingConfirmationEnabled, NotificationChannel notificationChannel) {}

    public record ConfirmationEmail(String to, String subject, String body) {}
}
