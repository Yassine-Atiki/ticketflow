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
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundCompensationService {

    static final String PAYMENT_NOT_FOUND = "PAYMENT_NOT_FOUND";
    static final String PAYMENT_NOT_REFUNDABLE = "PAYMENT_NOT_REFUNDABLE";
    static final String REFUND_FAILED = "REFUND_FAILED";

    private final PaymentRepo payments;
    private final PaymentRefundRequestRepo requests;
    private final PaymentBookingCompensationRepo compensations;
    private final PaymentCompensationStore store;
    private final PaymentRefundRequestStore requestStore;
    private final PaymentOutboxService outbox;
    private final BookingLookupService bookings;

    public PaymentRefundCompensationService(
            PaymentRepo payments,
            PaymentRefundRequestRepo requests,
            PaymentBookingCompensationRepo compensations,
            PaymentCompensationStore store,
            PaymentRefundRequestStore requestStore,
            PaymentOutboxService outbox,
            BookingLookupService bookings) {
        this.payments = payments;
        this.requests = requests;
        this.compensations = compensations;
        this.store = store;
        this.requestStore = requestStore;
        this.outbox = outbox;
        this.bookings = bookings;
    }

    @Transactional
    public void handle(RefundCommand command) {
        payments.findByBookingIdForUpdate(command.bookingId());
        PaymentRefundRequest existing = lock(command.requestId());
        if (existing != null) {
            accept(existing, command);
            return;
        }

        PaymentRefundRequest request;
        try {
            request = requestStore.insert(new PaymentRefundRequest(
                    command.requestId(),
                    command.bookingId(),
                    command.paymentId(),
                    command.cancellationId(),
                    command.correlationId(),
                    command.reason()));
        } catch (DataIntegrityViolationException | UnexpectedRollbackException ex) {
            PaymentRefundRequest raced = requestStore.find(command.requestId())
                    .orElseThrow(() -> ex);
            accept(lockOr(raced), command);
            return;
        }
        accept(lockOr(request), command);
    }

    @Transactional
    public void onPaymentSucceeded(Payment payment) {
        payments.findByBookingIdForUpdate(payment.getBookingId());
        if (!coveredByValidRequest(payment)) {
            return;
        }
        Payment locked = payments.findByIdForUpdate(payment.getId()).orElse(payment);
        refundIfNeeded(locked);
        completeWaiting(payment.getBookingId());
    }

    @Transactional
    public void onPaymentClosedWithoutCapture(Payment payment) {
        payments.findByBookingIdForUpdate(payment.getBookingId());
        if (!coveredByValidRequest(payment)) {
            return;
        }
        completeWaiting(payment.getBookingId());
    }

    @Transactional
    public void onBookingClosed(UUID bookingId) {
        payments.findByBookingIdForUpdate(bookingId);
        completeWaiting(bookingId);
        for (PaymentRefundRequest waiting : requests.findByBookingIdAndStatusForUpdate(
                bookingId, RefundRequestStatus.WAITING)) {
            succeed(waiting);
            requests.save(waiting);
        }
    }

    private void accept(PaymentRefundRequest request, RefundCommand command) {
        requireSameCommand(request, command);
        rememberCompensation(command);
        if (request.getStatus() != RefundRequestStatus.WAITING) {
            republish(request);
        } else {
            complete(request);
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
        payments.findByBookingIdForUpdate(bookingId);
        for (PaymentRefundRequest waiting : requests.findByBookingIdAndStatusForUpdate(
                bookingId, RefundRequestStatus.WAITING)) {
            complete(waiting);
        }
    }

    private void complete(PaymentRefundRequest request) {
        payments.findByBookingIdForUpdate(request.getBookingId());
        PaymentRefundRequest locked = lockOr(request);
        if (locked.getStatus() != RefundRequestStatus.WAITING) {
            republish(locked);
            return;
        }
        Payment payment = resolvePayment(locked);
        if (payment == null) {
            if (locked.getPaymentId() != null) {
                fail(locked, PAYMENT_NOT_FOUND);
                requests.save(locked);
            } else if (bookingClosedWithoutPayment(locked.getBookingId())) {
                succeed(locked);
                requests.save(locked);
            }
            return;
        }
        if (!locked.getBookingId().equals(payment.getBookingId())) {
            locked.attachPayment(payment.getId());
            fail(locked, PAYMENT_NOT_REFUNDABLE);
            requests.save(locked);
            return;
        }
        locked.attachPayment(payment.getId());
        switch (payment.getStatus()) {
            case SUCCEEDED, PARTIALLY_REFUNDED -> {
                refundIfNeeded(payment);
                succeed(locked);
            }
            case REFUNDED, CANCELLED -> succeed(locked);
            case PENDING -> {
                payment.cancel();
                outbox.enqueue(payment, "PaymentFailed");
                succeed(locked);
            }
            case FAILED -> fail(locked, PAYMENT_NOT_REFUNDABLE);
        }
        requests.save(locked);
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

    private boolean coveredByValidRequest(Payment payment) {
        return requests.findByBookingId(payment.getBookingId()).stream()
                .anyMatch(request -> covers(request, payment));
    }

    private boolean covers(PaymentRefundRequest request, Payment payment) {
        if (request.getStatus() == RefundRequestStatus.FAILED) {
            return false;
        }
        if (request.isRequestedPaymentRecorded()) {
            return request.getRequestedPaymentId() == null
                    || request.getRequestedPaymentId().equals(payment.getId());
        }
        if ("LATE_PAYMENT".equals(request.getReason()) && request.getPaymentId() != null) {
            return request.getPaymentId().equals(payment.getId());
        }
        return request.getRequestedPaymentId() == null
                || request.getRequestedPaymentId().equals(payment.getId())
                || (request.getPaymentId() != null && request.getPaymentId().equals(payment.getId()));
    }

    private void succeed(PaymentRefundRequest request) {
        if (request.getPaymentId() == null) {
            request.complete(null);
            return;
        }
        UUID eventId = outbox.enqueueRefundResult(request, "PaymentRefunded", null);
        request.complete(eventId);
    }

    private static void requireSameCommand(PaymentRefundRequest existing, RefundCommand command) {
        if (!existing.getBookingId().equals(command.bookingId())
                || !sameRequestedPayment(existing, command.paymentId())
                || !Objects.equals(existing.getCancellationId(), command.cancellationId())
                || !existing.getCorrelationId().equals(command.correlationId())
                || !Objects.equals(existing.getReason(), command.reason())) {
            throw new IllegalArgumentException("Refund requestId was reused with different parameters.");
        }
    }

    private static boolean sameRequestedPayment(PaymentRefundRequest existing, UUID commandPaymentId) {
        if (existing.isRequestedPaymentRecorded()) {
            return Objects.equals(existing.getRequestedPaymentId(), commandPaymentId);
        }
        if (commandPaymentId == null) {
            return true;
        }
        return Objects.equals(existing.getRequestedPaymentId(), commandPaymentId)
                || Objects.equals(existing.getPaymentId(), commandPaymentId);
    }

    private void fail(PaymentRefundRequest request, String failureCode) {
        if (request.getPaymentId() == null) {
            throw new IllegalStateException("A definitive refund failure requires paymentId");
        }
        UUID eventId = outbox.enqueueRefundResult(request, "PaymentRefundFailed", failureCode);
        request.fail(eventId, failureCode);
    }

    private void republish(PaymentRefundRequest request) {
        if (request.getPaymentId() == null || request.getResultEventId() == null) {
            return;
        }
        String eventType = request.getStatus() == RefundRequestStatus.FAILED
                ? "PaymentRefundFailed"
                : "PaymentRefunded";
        outbox.requeueRefundResult(request, eventType, request.getFailureCode());
    }

    private PaymentRefundRequest lock(UUID requestId) {
        return requests.findByIdForUpdate(requestId).orElse(null);
    }

    private PaymentRefundRequest lockOr(PaymentRefundRequest request) {
        PaymentRefundRequest locked = lock(request.getRequestId());
        return locked == null ? request : locked;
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
