package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentBookingCompensation;
import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.entities.RefundRequestStatus;
import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.repos.PaymentBookingCompensationRepo;
import com.ticketflow.paymentservice.repos.PaymentRefundRequestRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundCompensationService {

    static final String PAYMENT_NOT_FOUND = "PAYMENT_NOT_FOUND";
    static final String PAYMENT_NOT_REFUNDABLE = "PAYMENT_NOT_REFUNDABLE";
    static final String REFUND_FAILED = "REFUND_FAILED";

    private static final Logger log = LoggerFactory.getLogger(PaymentRefundCompensationService.class);

    private final PaymentRepo payments;
    private final PaymentRefundRequestRepo requests;
    private final PaymentBookingCompensationRepo compensations;
    private final PaymentCompensationStore store;
    private final PaymentOutboxService outbox;
    private final BookingLookupService bookings;

    public PaymentRefundCompensationService(
            PaymentRepo payments,
            PaymentRefundRequestRepo requests,
            PaymentBookingCompensationRepo compensations,
            PaymentCompensationStore store,
            PaymentOutboxService outbox,
            BookingLookupService bookings) {
        this.payments = payments;
        this.requests = requests;
        this.compensations = compensations;
        this.store = store;
        this.outbox = outbox;
        this.bookings = bookings;
    }

    @Transactional
    public void handle(RefundCommand command) {
        PaymentRefundRequest existing = requests.findById(command.requestId()).orElse(null);
        if (existing != null) {
            if (existing.getStatus() != RefundRequestStatus.WAITING) {
                republish(existing);
            } else {
                complete(existing);
            }
            return;
        }

        rememberCompensation(command);
        PaymentRefundRequest request = requests.save(new PaymentRefundRequest(
                command.requestId(),
                command.bookingId(),
                command.paymentId(),
                command.cancellationId(),
                command.correlationId(),
                command.reason()));
        complete(request);
    }

    @Transactional
    public void onPaymentSucceeded(Payment payment) {
        if (!compensations.existsById(payment.getBookingId())) {
            return;
        }
        Payment locked = payments.findByIdForUpdate(payment.getId()).orElse(payment);
        refundIfNeeded(locked);
        completeWaiting(payment.getBookingId());
    }

    @Transactional
    public void onPaymentClosedWithoutCapture(Payment payment) {
        if (!compensations.existsById(payment.getBookingId())) {
            return;
        }
        completeWaiting(payment.getBookingId());
    }

    @Transactional
    public void onBookingClosed(UUID bookingId) {
        completeWaiting(bookingId);
        for (PaymentRefundRequest waiting : requests.findByBookingIdAndStatus(
                bookingId, RefundRequestStatus.WAITING)) {
            succeed(waiting);
            requests.save(waiting);
        }
    }

    private void rememberCompensation(RefundCommand command) {
        if (compensations.existsById(command.bookingId())) {
            return;
        }
        try {
            store.remember(new PaymentBookingCompensation(
                    command.bookingId(),
                    command.cancellationId(),
                    command.correlationId(),
                    command.reason()));
        } catch (DataIntegrityViolationException | UnexpectedRollbackException ignored) {
            // Another request already persisted the booking compensation.
        }
    }

    private void completeWaiting(UUID bookingId) {
        for (PaymentRefundRequest waiting : requests.findByBookingIdAndStatus(
                bookingId, RefundRequestStatus.WAITING)) {
            complete(waiting);
        }
    }

    private void complete(PaymentRefundRequest request) {
        Payment payment = resolvePayment(request);
        if (payment == null) {
            if (request.getPaymentId() != null) {
                fail(request, PAYMENT_NOT_FOUND);
                requests.save(request);
            } else if (bookingClosedWithoutPayment(request.getBookingId())) {
                succeed(request);
                requests.save(request);
            }
            return;
        }
        if (!request.getBookingId().equals(payment.getBookingId())) {
            request.attachPayment(payment.getId());
            fail(request, PAYMENT_NOT_REFUNDABLE);
            requests.save(request);
            return;
        }
        request.attachPayment(payment.getId());
        try {
            switch (payment.getStatus()) {
                case SUCCEEDED, PARTIALLY_REFUNDED -> {
                    refundIfNeeded(payment);
                    succeed(request);
                }
                case REFUNDED, CANCELLED -> succeed(request);
                case PENDING -> {
                    payment.cancel();
                    outbox.enqueue(payment, "PaymentFailed");
                    succeed(request);
                }
                case FAILED -> fail(request, PAYMENT_NOT_REFUNDABLE);
            }
        } catch (RuntimeException ex) {
            log.warn("Refund compensation failed for request {}", request.getRequestId(), ex);
            fail(request, REFUND_FAILED);
        }
        requests.save(request);
    }

    private Payment resolvePayment(PaymentRefundRequest request) {
        if (request.getPaymentId() != null) {
            return payments.findByIdForUpdate(request.getPaymentId()).orElse(null);
        }
        List<Payment> candidates = payments.findByBookingIdForUpdate(request.getBookingId());
        return candidates.stream()
                .min(Comparator.comparingInt(this::priority))
                .orElse(null);
    }

    private int priority(Payment payment) {
        return switch (payment.getStatus()) {
            case SUCCEEDED, PARTIALLY_REFUNDED -> 0;
            case REFUNDED -> 1;
            case PENDING -> 2;
            case CANCELLED -> 3;
            case FAILED -> 4;
        };
    }

    private void refundIfNeeded(Payment payment) {
        if (payment.getStatus() == PaymentStatus.SUCCEEDED
                || payment.getStatus() == PaymentStatus.PARTIALLY_REFUNDED) {
            payment.refundRemaining();
        }
    }

    private boolean bookingClosedWithoutPayment(UUID bookingId) {
        try {
            BookingSnapshot booking = bookings.requireBooking(bookingId);
            return "CANCELLED".equals(booking.status()) || "EXPIRED".equals(booking.status());
        } catch (BookingNotFoundException missing) {
            return true;
        }
    }

    private void succeed(PaymentRefundRequest request) {
        UUID eventId = outbox.enqueueRefundResult(request, "PaymentRefunded", null);
        request.complete(eventId);
    }

    private void fail(PaymentRefundRequest request, String failureCode) {
        if (request.getPaymentId() == null) {
            throw new IllegalStateException("A definitive refund failure requires paymentId");
        }
        UUID eventId = outbox.enqueueRefundResult(request, "PaymentRefundFailed", failureCode);
        request.fail(eventId, failureCode);
    }

    private void republish(PaymentRefundRequest request) {
        String eventType = request.getStatus() == RefundRequestStatus.FAILED
                ? "PaymentRefundFailed"
                : "PaymentRefunded";
        outbox.requeueRefundResult(request, eventType, request.getFailureCode());
    }

    public record RefundCommand(
            UUID requestId,
            UUID bookingId,
            UUID paymentId,
            UUID cancellationId,
            String correlationId,
            String reason) {
    }
}
