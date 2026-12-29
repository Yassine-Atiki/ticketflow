package com.ticketflow.paymentservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentRefundOperation;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.exceptions.BookingNotPayableException;
import com.ticketflow.paymentservice.exceptions.IdempotencyConflictException;
import com.ticketflow.paymentservice.exceptions.InvalidPaymentException;
import com.ticketflow.paymentservice.exceptions.PaymentNotFoundException;
import com.ticketflow.paymentservice.repos.PaymentRefundOperationRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    PaymentRepo repo;

    @Mock
    PaymentRefundOperationRepo refunds;

    @Mock
    BookingLookupService bookings;

    @Mock
    PaymentOutboxService outbox;

    @Mock
    PaymentRefundCompensationService compensation;

    PaymentService service;

    private final UUID bookingId = UUID.fromString("3fa85f64-5717-4562-b3fc-2c963f66afa6");
    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @BeforeEach
    void setUp() {
        service = new PaymentService(repo, refunds, bookings, outbox, compensation, true);
    }

    @Test
    void initiateTakesAmountFromTheBooking() {
        when(repo.findByIdempotencyKey("key-2")).thenReturn(Optional.empty());
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(payableBooking());
        when(repo.existsByBookingIdAndStatusIn(any(), any())).thenReturn(false);
        when(repo.findByActiveBookingId(bookingId)).thenReturn(Optional.empty());
        when(repo.saveAndFlush(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        Payment saved = service.initiate(customerId, bookingId, null, "key-2", "sara");

        assertThat(saved.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(saved.getAmount()).isEqualByComparingTo("150.00");
        assertThat(saved.getCurrency()).isEqualTo("MAD");
        assertThat(saved.getCustomerId()).isEqualTo(customerId);
        assertThat(saved.getActiveBookingId()).isEqualTo(bookingId);
        assertThat(saved.getCorrelationId()).isNotEqualTo("key-2");
        assertThat(UUID.fromString(saved.getCorrelationId()).toString())
                .isEqualTo(saved.getCorrelationId());
        verify(outbox, never()).enqueue(any(), any());
    }

    @Test
    void initiateRejectsABookingThatIsNotPendingPayment() {
        when(repo.findByIdempotencyKey("key-3")).thenReturn(Optional.empty());
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(new BookingSnapshot(
                bookingId, customerId, "CONFIRMED", new BigDecimal("150.00"), "MAD", Instant.now().plusSeconds(60)));

        assertThatThrownBy(() -> service.initiate(customerId, bookingId, null, "key-3", "sara"))
                .isInstanceOf(BookingNotPayableException.class);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void initiateRejectsASecondOpenPaymentForTheSameBooking() {
        when(repo.findByIdempotencyKey("key-4")).thenReturn(Optional.empty());
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(payableBooking());
        when(repo.existsByBookingIdAndStatusIn(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.initiate(customerId, bookingId, null, "key-4", "sara"))
                .isInstanceOf(BookingNotPayableException.class);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void simulateRejectsSuccessWhenTheBookingHoldHasExpired() {
        Payment pending = pendingPayment();
        when(repo.findByIdForUpdate(pending.getId())).thenReturn(Optional.of(pending));
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(new BookingSnapshot(
                bookingId, customerId, "PENDING_PAYMENT", new BigDecimal("150.00"), "MAD",
                Instant.now().minusSeconds(5)));

        assertThatThrownBy(() -> service.simulate(pending.getId(), customerId, false, "SUCCEEDED"))
                .isInstanceOf(BookingNotPayableException.class);
        verify(outbox, never()).enqueue(any(), any());
    }

    @Test
    void simulateSuccessPublishesPaymentSucceeded() {
        Payment pending = pendingPayment();
        when(repo.findByIdForUpdate(pending.getId())).thenReturn(Optional.of(pending));
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(payableBooking());

        Payment result = service.simulate(pending.getId(), customerId, false, "SUCCEEDED");

        assertThat(result.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(outbox).enqueue(pending, "PaymentSucceeded");
        verify(compensation).onPaymentSucceeded(pending);
    }

    @Test
    void refundReplaysTheSameIdempotencyKey() {
        Payment payment = succeededPayment();
        when(refunds.findByIdempotencyKey("refund-1")).thenReturn(Optional.of(
                new PaymentRefundOperation(payment.getId(), "refund-1", new BigDecimal("50.00"),
                        new BigDecimal("50.00"))));
        when(repo.findById(payment.getId())).thenReturn(Optional.of(payment));

        Payment replayed = service.refund(
                payment.getId(), customerId, false, new BigDecimal("50.00"), "refund-1");

        assertThat(replayed).isSameAs(payment);
        verify(repo, never()).findByIdForUpdate(any());
        verify(outbox, never()).enqueueCustomerRefund(any(), any());
    }

    @Test
    void refundRejectsAReusedKeyWithADifferentAmount() {
        Payment payment = succeededPayment();
        when(refunds.findByIdempotencyKey("refund-1")).thenReturn(Optional.of(
                new PaymentRefundOperation(payment.getId(), "refund-1", new BigDecimal("50.00"),
                        new BigDecimal("50.00"))));

        assertThatThrownBy(() -> service.refund(
                payment.getId(), customerId, false, new BigDecimal("20.00"), "refund-1"))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void refundPublishesPaymentRefunded() {
        Payment payment = succeededPayment();
        when(refunds.findByIdempotencyKey("refund-2")).thenReturn(Optional.empty());
        when(repo.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(refunds.saveAndFlush(any(PaymentRefundOperation.class))).thenAnswer(inv -> inv.getArgument(0));

        Payment refunded = service.refund(
                payment.getId(), customerId, false, new BigDecimal("50.00"), "refund-2");

        assertThat(refunded.getStatus()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
        assertThat(refunded.getRefundedAmount()).isEqualByComparingTo("50.00");
        verify(outbox).enqueueCustomerRefund(payment, new BigDecimal("50.00"));
    }

    @Test
    void sameKeyAndDifferentBookingConflicts() {
        Payment existing = pendingPayment();
        when(repo.findByIdempotencyKey("key-2")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.initiate(
                customerId, UUID.randomUUID(), null, "key-2", "sara"))
                .isInstanceOf(IdempotencyConflictException.class);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void rejectsACardNumberInThePayerName() {
        when(repo.findByIdempotencyKey("key-5")).thenReturn(Optional.empty());
        when(bookings.requireOwnedBooking(bookingId, customerId, false)).thenReturn(payableBooking());
        when(repo.existsByBookingIdAndStatusIn(any(), any())).thenReturn(false);
        when(repo.findByActiveBookingId(bookingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.initiate(
                customerId, bookingId, null, "key-5", "4242 4242 4242 4242"))
                .isInstanceOf(InvalidPaymentException.class);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void getThrowsWhenMissing() {
        UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(id)).isInstanceOf(PaymentNotFoundException.class);
    }

    private BookingSnapshot payableBooking() {
        return new BookingSnapshot(
                bookingId, customerId, "PENDING_PAYMENT", new BigDecimal("150.00"), "MAD", Instant.now().plusSeconds(600));
    }

    private Payment pendingPayment() {
        return new Payment(
                customerId, bookingId, "sara", new BigDecimal("150.00"), "MAD",
                "SIMULATED", "key-2", "key-2", PaymentStatus.PENDING);
    }

    private Payment succeededPayment() {
        return new Payment(
                customerId, bookingId, "sara", new BigDecimal("150.00"), "MAD",
                "SIMULATED", "key-ok", "corr-ok", PaymentStatus.SUCCEEDED);
    }
}
