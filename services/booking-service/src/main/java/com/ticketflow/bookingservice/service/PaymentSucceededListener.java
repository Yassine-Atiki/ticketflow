package com.ticketflow.bookingservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Consomme {@code payment.succeeded} et confirme la reservation correspondante.
 *
 * <p>Un message illisible ou une enveloppe invalide lève une
 * {@link IllegalArgumentException} : erreur non reessayable, publiee directement
 * dans le DLT. Les autres erreurs (base indisponible, reservation encore absente)
 * sont reessayees de facon bornee par {@code BookingKafkaErrorConfiguration}.</p>
 */
@Component
@ConditionalOnProperty(
        name = "booking.payment-listener.enabled",
        havingValue = "true"
)
public class PaymentSucceededListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentSucceededListener.class);

    private final ObjectMapper objectMapper;
    private final BookingConfirmationService confirmation;

    public PaymentSucceededListener(
            ObjectMapper objectMapper, BookingConfirmationService confirmation
    ) {
        this.objectMapper = objectMapper;
        this.confirmation = confirmation;
    }

    @KafkaListener(
            topics = "${booking.kafka.topics.payment-succeeded:payment.succeeded}",
            groupId = "${booking.kafka.payment-group-id:booking-service}"
    )
    public void onPaymentSucceeded(String json) {
        PaymentSucceeded event;

        try {
            event = objectMapper.readValue(json, PaymentSucceeded.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Message PaymentSucceeded illisible.", exception);
        }

        if (event == null
                || !"PaymentSucceeded".equals(event.eventType())
                || event.schemaVersion() != 1
                || event.eventId() == null
                || event.paymentId() == null
                || event.bookingId() == null
                || event.occurredAt() == null
                || !BookingConfirmationService.isValidCorrelationId(
                        event.correlationId())) {
            throw new IllegalArgumentException("Message PaymentSucceeded invalide.");
        }

        var result = confirmation.processPayment(
                event.bookingId(), event.paymentId().toString(), Instant.now(), event.correlationId()
        );
        switch (result) {
            case REVIEW_REQUIRED -> log.warn(
                    "Payment {} requires review for booking {}.",
                    event.paymentId(), event.bookingId()
            );
            case DUPLICATE -> log.info(
                    "Payment {} already applied to booking {}.",
                    event.paymentId(), event.bookingId()
            );
            case CONFIRMED -> log.info(
                    "Booking {} confirmed by payment {} with correlationId {}.",
                    event.bookingId(), event.paymentId(), event.correlationId()
            );
        }
    }

    record PaymentSucceeded(
            UUID eventId,
            String eventType,
            int schemaVersion,
            Instant occurredAt,
            UUID paymentId,
            UUID bookingId,
            String correlationId
    ) {}
}
