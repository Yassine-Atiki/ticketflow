package com.ticketflow.paymentservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@EmbeddedKafka(
        partitions = 1,
        topics = {
                "payment.succeeded",
                "payment.failed",
                "payment.refunded",
                "payment.refund.failed",
                "booking.cancelled",
                "booking.expired",
                "payment.refund.requested"
        })
@TestPropertySource(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.listener.auto-startup=true",
        "payment.outbox-publisher.enabled=true",
        "payment.outbox-publisher.delay=PT0.2S",
        "payment.booking-listener.enabled=true",
        "payment.refund-listener.enabled=true",
        "payment.kafka.booking-group-id=payment-kafka-it-bookings",
        "payment.kafka.refund-group-id=payment-kafka-it-refunds"
})
class PaymentKafkaIntegrationTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    PaymentOutboxRepo outboxRepo;

    @Autowired
    PaymentOutboxPublisher publisher;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    org.springframework.kafka.test.EmbeddedKafkaBroker embeddedKafka;

    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @Test
    void succeededPaymentIsPublishedOnceOnKafka() {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId));

        Payment pending = payments.initiate(customerId, bookingId, null, "kafka-success-" + bookingId, "sara");
        payments.simulate(pending.getId(), customerId, false, "SUCCEEDED");

        awaitPublished();
        ConsumerRecord<String, String> record = consume("payment.succeeded");
        assertThat(record.key()).isEqualTo(bookingId.toString());
        assertThat(record.value()).contains("\"eventType\":\"PaymentSucceeded\"");
        assertThat(record.value()).contains(pending.getId().toString());
        assertThat(record.value()).contains(bookingId.toString());
        assertThat(outboxRepo.findAll())
                .filteredOn(message -> "PaymentSucceeded".equals(message.getEventType()))
                .allMatch(message -> message.getPublishedAt() != null);
    }

    @Test
    void bookingCancelledEventClosesAPendingPaymentThroughKafka() throws Exception {
        UUID bookingId = UUID.randomUUID();
        Payment pending = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("20.00"), "MAD",
                "SIMULATED", "kafka-cancel-" + bookingId, UUID.randomUUID().toString(),
                PaymentStatus.PENDING));
        UUID eventId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "BookingCancelled",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "payload": {
                    "bookingId": "%s",
                    "customerId": "%s",
                    "eventId": "%s",
                    "status": "CANCELLED"
                  }
                }
                """.formatted(eventId, Instant.now(), bookingId, bookingId, customerId, UUID.randomUUID());

        kafka.send("booking.cancelled", bookingId.toString(), json).get();

        awaitStatus(pending.getId(), PaymentStatus.CANCELLED);
        kafka.send("booking.cancelled", bookingId.toString(), json).get();
        Thread.sleep(500);
        assertThat(paymentRepo.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
    }

    private void awaitPublished() {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            publisher.publishNext();
            boolean published = outboxRepo.findAll().stream()
                    .anyMatch(message -> "PaymentSucceeded".equals(message.getEventType())
                            && message.getPublishedAt() != null);
            if (published) {
                return;
            }
            sleep();
        }
        throw new AssertionError("PaymentSucceeded was not published");
    }

    private void awaitStatus(UUID paymentId, PaymentStatus status) {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            if (paymentRepo.findById(paymentId).orElseThrow().getStatus() == status) {
                return;
            }
            sleep();
        }
        throw new AssertionError("Payment did not reach " + status);
    }

    private ConsumerRecord<String, String> consume(String topic) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(
                "payment-kafka-it-" + UUID.randomUUID(), "true", embeddedKafka);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            return KafkaTestUtils.getSingleRecord(consumer, topic, Duration.ofSeconds(10));
        }
    }

    private BookingSnapshot payable(UUID bookingId) {
        return new BookingSnapshot(
                bookingId, customerId, "PENDING_PAYMENT",
                new BigDecimal("50.00"), "MAD", Instant.now().plusSeconds(600));
    }

    private static void sleep() {
        try {
            Thread.sleep(150);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
