package com.ticketflow.paymentservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@TestPropertySource(properties = "payment.booking-listener.enabled=true")
class PaymentWorkflowIntegrationTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    BookingLifecycleListener bookingListener;

    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @Test
    void concurrentCreatesKeepASingleOpenPayment() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId));
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(2);
        var created = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                int index = i;
                pool.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        payments.initiate(customerId, bookingId, null, "concurrent-" + bookingId + "-" + index, "sara");
                        created.incrementAndGet();
                    } catch (RuntimeException ignored) {
                        // The losing request is rejected by the unique booking constraint.
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(created.get()).isEqualTo(1);
        assertThat(paymentRepo.findByBookingIdOrderByCreatedAtDesc(bookingId)).hasSize(1);
    }

    @Test
    void bookingCancellationClosesAPendingPaymentOnce() {
        UUID bookingId = UUID.randomUUID();
        Payment pending = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("20.00"), "MAD",
                "SIMULATED", "cancel-" + bookingId, UUID.randomUUID().toString(),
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

        bookingListener.onBookingCancelled(json);
        bookingListener.onBookingCancelled(json);

        assertThat(paymentRepo.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
    }

    @Test
    void bookingExpirationRefundsALateSucceededPayment() {
        UUID bookingId = UUID.randomUUID();
        Payment payment = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("30.00"), "MAD",
                "SIMULATED", "expire-" + bookingId, UUID.randomUUID().toString(),
                PaymentStatus.SUCCEEDED));
        UUID eventId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "BookingExpired",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "payload": {
                    "bookingId": "%s",
                    "customerId": "%s",
                    "eventId": "%s"
                  }
                }
                """.formatted(eventId, Instant.now(), bookingId, bookingId, customerId, UUID.randomUUID());

        bookingListener.onBookingExpired(json);

        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    private BookingSnapshot payable(UUID bookingId) {
        return new BookingSnapshot(
                bookingId, customerId, "PENDING_PAYMENT",
                new BigDecimal("50.00"), "MAD", Instant.now().plusSeconds(600));
    }
}
