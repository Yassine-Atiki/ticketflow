package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "payment.booking-listener.enabled", havingValue = "true", matchIfMissing = true)
public class BookingLifecycleListener {

    private static final Logger log = LoggerFactory.getLogger(BookingLifecycleListener.class);

    private final ObjectMapper mapper;
    private final PaymentRepo payments;
    private final PaymentOutboxService outbox;
    private final PaymentRefundCompensationService compensation;
    private final PaymentProcessedEvents processedEvents;

    public BookingLifecycleListener(
            ObjectMapper mapper,
            PaymentRepo payments,
            PaymentOutboxService outbox,
            PaymentRefundCompensationService compensation,
            PaymentProcessedEvents processedEvents) {
        this.mapper = mapper;
        this.payments = payments;
        this.outbox = outbox;
        this.compensation = compensation;
        this.processedEvents = processedEvents;
    }

    @KafkaListener(
            topics = "${payment.kafka.topics.booking-cancelled:booking.cancelled}",
            groupId = "${payment.kafka.booking-group-id:payment-service-bookings}")
    @Transactional
    public void onBookingCancelled(String json) {
        handle(json, "BookingCancelled");
    }

    @KafkaListener(
            topics = "${payment.kafka.topics.booking-expired:booking.expired}",
            groupId = "${payment.kafka.booking-group-id:payment-service-bookings}")
    @Transactional
    public void onBookingExpired(String json) {
        handle(json, "BookingExpired");
    }

    private void handle(String json, String expectedType) {
        try {
            process(json, expectedType);
        } catch (RuntimeException exception) {
            log.error("Failed to handle {}.", expectedType, exception);
            throw exception;
        }
    }

    private void process(String json, String expectedType) {
        JsonNode event;
        try {
            event = mapper.readTree(json);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unreadable " + expectedType + " message.", exception);
        }
        if (event == null
                || !expectedType.equals(text(event, "eventType"))
                || event.path("schemaVersion").asInt() != 1
                || !event.hasNonNull("eventId")) {
            throw new IllegalArgumentException("Invalid " + expectedType + " message.");
        }
        UUID eventId = UUID.fromString(event.get("eventId").asText());
        if (processedEvents.alreadyProcessed(eventId)) {
            return;
        }
        UUID bookingId = uuid(event.path("payload"), "bookingId");
        if (bookingId == null && event.hasNonNull("aggregateId")) {
            bookingId = UUID.fromString(event.get("aggregateId").asText());
        }
        if (bookingId == null) {
            throw new IllegalArgumentException("Invalid " + expectedType + " message.");
        }
        List<Payment> locked = payments.findByBookingIdForUpdate(bookingId);
        if (processedEvents.alreadyProcessed(eventId)) {
            return;
        }
        for (Payment payment : locked) {
            if (payment.getStatus() == PaymentStatus.PENDING) {
                payment.cancel();
                outbox.enqueue(payment, "PaymentFailed");
                compensation.onPaymentClosedWithoutCapture(payment);
            } else if (payment.getStatus() == PaymentStatus.SUCCEEDED
                    || payment.getStatus() == PaymentStatus.PARTIALLY_REFUNDED) {
                compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                        eventId,
                        bookingId,
                        payment.getId(),
                        eventId,
                        payment.getCorrelationId(),
                        expectedType));
            }
        }
        compensation.onBookingClosed(bookingId);
        processedEvents.markProcessed(eventId, expectedType);
    }

    private static String text(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : UUID.fromString(value);
    }
}
