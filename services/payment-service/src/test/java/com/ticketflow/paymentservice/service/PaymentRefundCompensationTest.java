package com.ticketflow.paymentservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentOutbox;
import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.entities.RefundRequestStatus;
import com.ticketflow.paymentservice.repos.PaymentBookingCompensationRepo;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRefundRequestRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@TestPropertySource(properties = "payment.refund-listener.enabled=true")
class PaymentRefundCompensationTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Autowired
    PaymentRefundCompensationService compensation;

    @Autowired
    PaymentRefundRequestedListener listener;

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    PaymentRefundRequestRepo requestRepo;

    @Autowired
    PaymentBookingCompensationRepo compensationRepo;

    @Autowired
    PaymentOutboxRepo outboxRepo;

    @Autowired
    ObjectMapper mapper;

    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @BeforeEach
    void clean() {
        outboxRepo.deleteAll();
        requestRepo.deleteAll();
        compensationRepo.deleteAll();
        paymentRepo.deleteAll();
        when(bookingClient.getBooking(any())).thenAnswer(invocation -> {
            UUID bookingId = invocation.getArgument(0);
            return new BookingSnapshot(
                    bookingId, customerId, "PENDING_PAYMENT",
                    new BigDecimal("80.00"), "MAD", Instant.now().plusSeconds(600));
        });
    }

    @Test
    void succeededPaymentIsRefundedOnceForTwoRequestIds() {
        Payment payment = succeededPayment();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();

        compensation.handle(command(first, payment, cancellationId, correlation, null));
        compensation.handle(command(second, payment, cancellationId, correlation, null));

        Payment refunded = paymentRepo.findById(payment.getId()).orElseThrow();
        assertThat(refunded.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(refunded.getRefundedAmount()).isEqualByComparingTo("150.00");
        assertThat(requestRepo.findById(first).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(requestRepo.findById(second).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(results("PaymentRefunded")).hasSize(2);
        assertThat(results("PaymentRefunded"))
                .allSatisfy(node -> {
                    assertThat(node.path("payload").path("paymentId").asText())
                            .isEqualTo(payment.getId().toString());
                    assertThat(node.path("payload").has("failureCode")).isFalse();
                    assertThat(node.path("correlationId").asText()).isEqualTo(correlation);
                    assertThat(node.path("aggregateId").asText())
                            .isEqualTo(payment.getBookingId().toString());
                });
    }

    @Test
    void requestWithoutPaymentIdWaitsThenRefundsALateSuccess() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, null, cancellationId, correlation, null));

        PaymentRefundRequest waiting = requestRepo.findById(requestId).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(RefundRequestStatus.WAITING);
        assertThat(compensationRepo.existsById(bookingId)).isTrue();
        assertThat(results("PaymentRefunded")).isEmpty();
        assertThat(results("PaymentRefundFailed")).isEmpty();

        Payment pending = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("80.00"), "MAD",
                "SIMULATED", "late-" + bookingId, UUID.randomUUID().toString(),
                PaymentStatus.PENDING));
        payments.simulate(pending.getId(), customerId, false, "SUCCEEDED");

        Payment refunded = paymentRepo.findById(pending.getId()).orElseThrow();
        assertThat(refunded.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        PaymentRefundRequest completed = requestRepo.findById(requestId).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(completed.getPaymentId()).isEqualTo(pending.getId());
        assertThat(completed.getRequestedPaymentId()).isNull();
        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, null, cancellationId, correlation, null));
        assertThat(results("PaymentRefunded")).hasSize(1);
        JsonNode result = results("PaymentRefunded").getFirst();
        assertThat(result.path("payload").path("requestId").asText()).isEqualTo(requestId.toString());
        assertThat(result.path("payload").path("paymentId").asText()).isEqualTo(pending.getId().toString());
        assertThat(result.path("payload").path("cancellationId").asText())
                .isEqualTo(cancellationId.toString());
    }

    @Test
    void pendingPaymentIsCancelledWhenCompensationArrivesFirst() {
        Payment pending = paymentRepo.save(new Payment(
                customerId, UUID.randomUUID(), "sara", new BigDecimal("40.00"), "MAD",
                "SIMULATED", "pending-" + UUID.randomUUID(), UUID.randomUUID().toString(),
                PaymentStatus.PENDING));
        UUID requestId = UUID.randomUUID();

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, pending.getBookingId(), null, UUID.randomUUID(),
                UUID.randomUUID().toString(), null));

        assertThat(paymentRepo.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
        assertThat(results("PaymentFailed")).hasSize(1);
        assertThat(results("PaymentRefunded")).hasSize(1);
    }

    @Test
    void latePaymentRequestRefundsTheKnownPayment() {
        Payment payment = succeededPayment();
        UUID requestId = UUID.randomUUID();
        String correlation = payment.getCorrelationId();

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, payment.getBookingId(), payment.getId(), null, correlation, "LATE_PAYMENT"));

        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        JsonNode result = results("PaymentRefunded").getFirst();
        assertThat(result.path("payload").path("paymentId").asText()).isEqualTo(payment.getId().toString());
        assertThat(result.path("payload").has("cancellationId")).isFalse();
        assertThat(result.path("correlationId").asText()).isEqualTo(correlation);
    }

    @Test
    void unknownPaymentIdPublishesDefinitiveFailure() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, paymentId, null, UUID.randomUUID().toString(), "LATE_PAYMENT"));

        PaymentRefundRequest failed = requestRepo.findById(requestId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(RefundRequestStatus.FAILED);
        assertThat(failed.getFailureCode()).isEqualTo("PAYMENT_NOT_FOUND");
        JsonNode result = results("PaymentRefundFailed").getFirst();
        assertThat(result.path("payload").path("failureCode").asText()).isEqualTo("PAYMENT_NOT_FOUND");
        assertThat(result.path("payload").path("paymentId").asText()).isEqualTo(paymentId.toString());
    }

    @Test
    void failedPaymentPublishesNotRefundable() {
        Payment failed = paymentRepo.save(new Payment(
                customerId, UUID.randomUUID(), "sara", new BigDecimal("25.00"), "MAD",
                "SIMULATED", "fail-" + UUID.randomUUID(), UUID.randomUUID().toString(),
                PaymentStatus.PENDING));
        payments.simulate(failed.getId(), customerId, false, "FAILED");
        UUID requestId = UUID.randomUUID();

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, failed.getBookingId(), failed.getId(), UUID.randomUUID(),
                UUID.randomUUID().toString(), null));

        assertThat(requestRepo.findById(requestId).orElseThrow().getFailureCode())
                .isEqualTo("PAYMENT_NOT_REFUNDABLE");
        assertThat(results("PaymentRefundFailed")).hasSize(1);
    }

    @Test
    void replayOfTheSameRequestIdDoesNotRefundTwice() {
        Payment payment = succeededPayment();
        UUID requestId = UUID.randomUUID();
        var command = command(requestId, payment, UUID.randomUUID(), UUID.randomUUID().toString(), null);

        compensation.handle(command);
        PaymentOutbox published = outboxRepo.findAll().stream()
                .filter(message -> "PaymentRefunded".equals(message.getEventType()))
                .findFirst()
                .orElseThrow();
        published.markPublished();
        outboxRepo.save(published);

        compensation.handle(command);

        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getRefundedAmount())
                .isEqualByComparingTo("150.00");
        assertThat(results("PaymentRefunded")).hasSize(1);
        PaymentOutbox republished = outboxRepo.findById(published.getEventId()).orElseThrow();
        assertThat(republished.getPublishedAt()).isNull();
        assertThat(republished.getEventId()).isEqualTo(published.getEventId());
    }

    @Test
    void unpaidCompensationCompletesWhenTheBookingIsAlreadyClosed() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(new BookingSnapshot(
                bookingId, customerId, "CANCELLED",
                new BigDecimal("80.00"), "MAD", Instant.now().plusSeconds(600)));

        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, null, cancellationId, UUID.randomUUID().toString(), null));

        PaymentRefundRequest completed = requestRepo.findById(requestId).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(completed.getPaymentId()).isNull();
        assertThat(results("PaymentRefunded")).isEmpty();
        assertThat(results("PaymentRefundFailed")).isEmpty();
    }

    @Test
    void bookingCancellationCompletesAWaitingUnpaidCompensation() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, null, UUID.randomUUID(), UUID.randomUUID().toString(), null));
        assertThat(requestRepo.findById(requestId).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.WAITING);

        compensation.onBookingClosed(bookingId);

        assertThat(requestRepo.findById(requestId).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(results("PaymentRefunded")).isEmpty();
    }

    @Test
    void reusedRequestIdWithDifferentParametersIsRejected() {
        Payment payment = succeededPayment();
        UUID requestId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();

        compensation.handle(command(requestId, payment, cancellationId, correlation, null));

        assertThatThrownBy(() -> compensation.handle(command(
                requestId, payment, UUID.randomUUID(), correlation, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getRefundedAmount())
                .isEqualByComparingTo("150.00");
        assertThat(results("PaymentRefunded")).hasSize(1);
    }

    @Test
    void concurrentRequestsRefundTheSamePaymentOnlyOnce() throws Exception {
        Payment payment = succeededPayment();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(2);
        var failure = new AtomicReference<Throwable>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                UUID requestId = UUID.randomUUID();
                pool.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        compensation.handle(command(
                                requestId, payment, cancellationId, correlation, null));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        failure.compareAndSet(null, ex);
                    } catch (RuntimeException ex) {
                        failure.compareAndSet(null, ex);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(failure.get()).isNull();

        Payment refunded = paymentRepo.findById(payment.getId()).orElseThrow();
        assertThat(refunded.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(refunded.getRefundedAmount()).isEqualByComparingTo("150.00");
        assertThat(requestRepo.count()).isEqualTo(2);
        assertThat(results("PaymentRefunded")).hasSize(2);
    }

    @Test
    void concurrentReplayOfTheSameRequestIdKeepsASingleResult() throws Exception {
        Payment payment = succeededPayment();
        UUID requestId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();
        var command = command(requestId, payment, cancellationId, correlation, null);
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(2);
        var failure = new AtomicReference<Throwable>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                pool.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        compensation.handle(command);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        failure.compareAndSet(null, ex);
                    } catch (RuntimeException ex) {
                        failure.compareAndSet(null, ex);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(failure.get()).isNull();
        assertThat(requestRepo.count()).isEqualTo(1);
        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getRefundedAmount())
                .isEqualByComparingTo("150.00");
        assertThat(results("PaymentRefunded")).hasSize(1);
    }

    @Test
    void concurrentRefundAndBookingCancellationPublishASingleResult() throws Exception {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, null, UUID.randomUUID(), UUID.randomUUID().toString(), null));
        Payment pending = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("80.00"), "MAD",
                "SIMULATED", "race-" + bookingId, UUID.randomUUID().toString(),
                PaymentStatus.SUCCEEDED));
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(2);
        var failure = new AtomicReference<Throwable>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            pool.submit(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    compensation.onPaymentSucceeded(pending);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    failure.compareAndSet(null, ex);
                } catch (RuntimeException ex) {
                    failure.compareAndSet(null, ex);
                } finally {
                    done.countDown();
                }
            });
            pool.submit(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    compensation.onBookingClosed(bookingId);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    failure.compareAndSet(null, ex);
                } catch (RuntimeException ex) {
                    failure.compareAndSet(null, ex);
                } finally {
                    done.countDown();
                }
            });
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(failure.get()).isNull();
        assertThat(requestRepo.findById(requestId).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.COMPLETED);
        assertThat(results("PaymentRefunded")).hasSize(1);
        assertThat(paymentRepo.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void rejectedRefundDoesNotCompensateALaterSuccess() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        compensation.handle(new PaymentRefundCompensationService.RefundCommand(
                requestId, bookingId, UUID.randomUUID(), null, UUID.randomUUID().toString(), "LATE_PAYMENT"));
        assertThat(requestRepo.findById(requestId).orElseThrow().getStatus())
                .isEqualTo(RefundRequestStatus.FAILED);

        Payment succeeded = paymentRepo.save(new Payment(
                customerId, bookingId, "sara", new BigDecimal("80.00"), "MAD",
                "SIMULATED", "after-reject-" + bookingId, UUID.randomUUID().toString(),
                PaymentStatus.SUCCEEDED));
        compensation.onPaymentSucceeded(succeeded);

        assertThat(paymentRepo.findById(succeeded.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(results("PaymentRefunded")).isEmpty();
    }

    @Test
    void listenerRejectsALatePaymentWithoutPaymentId() {
        UUID bookingId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "PaymentRefundRequested",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "correlationId": "%s",
                  "payload": {
                    "requestId": "%s",
                    "bookingId": "%s",
                    "reason": "LATE_PAYMENT"
                  }
                }
                """.formatted(
                requestId, Instant.now(), bookingId, UUID.randomUUID(), requestId, bookingId);

        assertThatThrownBy(() -> listener.onRefundRequested(json, bookingId.toString()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requestRepo.count()).isZero();
    }

    @Test
    void listenerAcceptsTheBookingEnvelope() {
        Payment payment = succeededPayment();
        UUID requestId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "PaymentRefundRequested",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "correlationId": "%s",
                  "payload": {
                    "requestId": "%s",
                    "cancellationId": "%s",
                    "bookingId": "%s",
                    "paymentId": "%s"
                  }
                }
                """.formatted(
                requestId, Instant.now(), payment.getBookingId(), correlation,
                requestId, cancellationId, payment.getBookingId(), payment.getId());

        listener.onRefundRequested(json, payment.getBookingId().toString());

        assertThat(paymentRepo.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(results("PaymentRefunded")).hasSize(1);
    }

    private Payment succeededPayment() {
        Payment payment = paymentRepo.save(new Payment(
                customerId, UUID.randomUUID(), "sara", new BigDecimal("150.00"), "MAD",
                "SIMULATED", "ok-" + UUID.randomUUID(), UUID.randomUUID().toString(),
                PaymentStatus.SUCCEEDED));
        return payment;
    }

    private PaymentRefundCompensationService.RefundCommand command(
            UUID requestId, Payment payment, UUID cancellationId, String correlation, String reason) {
        return new PaymentRefundCompensationService.RefundCommand(
                requestId, payment.getBookingId(), payment.getId(), cancellationId, correlation, reason);
    }

    private List<JsonNode> results(String eventType) {
        return outboxRepo.findAll().stream()
                .filter(message -> eventType.equals(message.getEventType()))
                .map(PaymentOutbox::getPayload)
                .map(mapper::readTree)
                .toList();
    }
}
