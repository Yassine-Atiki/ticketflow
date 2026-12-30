package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.entities.PaymentRefundOperation;
import com.ticketflow.paymentservice.entities.PaymentStatus;
import com.ticketflow.paymentservice.exceptions.BookingNotPayableException;
import com.ticketflow.paymentservice.exceptions.IdempotencyConflictException;
import com.ticketflow.paymentservice.exceptions.InvalidPaymentException;
import com.ticketflow.paymentservice.exceptions.InvalidPaymentStateException;
import com.ticketflow.paymentservice.exceptions.PaymentNotFoundException;
import com.ticketflow.paymentservice.exceptions.SimulationDisabledException;
import com.ticketflow.paymentservice.repos.PaymentRefundOperationRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final String SIMULATED = "SIMULATED";
    private static final Pattern CURRENCY = Pattern.compile("[A-Za-z]{3}");
    private static final Pattern PROVIDER = Pattern.compile("[A-Za-z0-9_-]{1,40}");
    private static final Pattern CARD_RUN = Pattern.compile("\\d(?:[\\s-]*\\d){12,18}");
    private static final EnumSet<PaymentStatus> OPEN_OR_PAID =
            EnumSet.of(PaymentStatus.PENDING, PaymentStatus.SUCCEEDED, PaymentStatus.PARTIALLY_REFUNDED);

    private final PaymentRepo repo;
    private final PaymentRefundOperationRepo refunds;
    private final BookingLookupService bookings;
    private final PaymentOutboxService outbox;
    private final PaymentRefundCompensationService compensation;
    private final boolean simulationEnabled;

    public PaymentService(
            PaymentRepo repo,
            PaymentRefundOperationRepo refunds,
            BookingLookupService bookings,
            PaymentOutboxService outbox,
            PaymentRefundCompensationService compensation,
            @Value("${payment.simulation.enabled:false}") boolean simulationEnabled) {
        this.repo = repo;
        this.refunds = refunds;
        this.bookings = bookings;
        this.outbox = outbox;
        this.compensation = compensation;
        this.simulationEnabled = simulationEnabled;
    }

    public Payment initiate(UUID customerId, UUID bookingId, String provider, String idempotencyKey,
                            String payerName) {
        String key = normalizeKey(idempotencyKey);
        String normalizedProvider = normalizeProvider(provider);
        if (customerId == null) {
            throw new InvalidPaymentException("Customer id is required");
        }
        if (bookingId == null) {
            throw new InvalidPaymentException("Booking id is required");
        }

        var existing = repo.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return replayInitiate(existing.get(), customerId, bookingId, normalizedProvider);
        }

        BookingSnapshot booking = bookings.requireOwnedBooking(bookingId, customerId, false);
        requirePayable(booking);
        if (repo.existsByBookingIdAndStatusIn(bookingId, OPEN_OR_PAID)
                || repo.findByActiveBookingId(bookingId).isPresent()) {
            throw new BookingNotPayableException("Booking already has an open or succeeded payment");
        }

        String name = payerName == null || payerName.isBlank() ? "Customer" : normalizeName(payerName);
        try {
            Payment payment = repo.saveAndFlush(new Payment(
                    customerId,
                    bookingId,
                    name,
                    booking.totalAmount().setScale(2, RoundingMode.UNNECESSARY),
                    booking.currency().toUpperCase(Locale.ROOT),
                    normalizedProvider,
                    key,
                    UUID.randomUUID().toString(),
                    PaymentStatus.PENDING));
            log.info("Initiated payment {} for booking {}", payment.getId(), bookingId);
            return payment;
        } catch (DataIntegrityViolationException ex) {
            return repo.findByIdempotencyKey(key)
                    .map(saved -> replayInitiate(saved, customerId, bookingId, normalizedProvider))
                    .orElseThrow(() -> new BookingNotPayableException(
                            "Booking already has an open or succeeded payment"));
        }
    }

    public Payment simulate(UUID paymentId, UUID customerId, boolean admin, String outcome) {
        requireSimulation();
        Payment payment = ownedForUpdate(paymentId, customerId, admin);
        if ("SUCCEEDED".equals(outcome)) {
            if (payment.getStatus() == PaymentStatus.SUCCEEDED) {
                return payment;
            }
            BookingSnapshot booking = bookings.requireOwnedBooking(
                    payment.getBookingId(), payment.getCustomerId(), admin);
            requirePayable(booking);
            if (booking.totalAmount() == null
                    || payment.getAmount().compareTo(booking.totalAmount().setScale(2, RoundingMode.UNNECESSARY)) != 0
                    || !payment.getCurrency().equalsIgnoreCase(booking.currency())) {
                throw new BookingNotPayableException("Booking amount no longer matches the payment");
            }
            transition(payment, payment::markSucceeded);
            outbox.enqueue(payment, "PaymentSucceeded");
            compensation.onPaymentSucceeded(payment);
            return payment;
        }
        if ("FAILED".equals(outcome)) {
            if (payment.getStatus() == PaymentStatus.FAILED) {
                return payment;
            }
            transition(payment, payment::markFailed);
            outbox.enqueue(payment, "PaymentFailed");
            compensation.onPaymentClosedWithoutCapture(payment);
            return payment;
        }
        throw new InvalidPaymentException("Outcome must be SUCCEEDED or FAILED");
    }

    public Payment cancel(UUID paymentId, UUID customerId, boolean admin) {
        Payment payment = ownedForUpdate(paymentId, customerId, admin);
        if (payment.getStatus() == PaymentStatus.CANCELLED) {
            return payment;
        }
        transition(payment, payment::cancel);
        outbox.enqueue(payment, "PaymentFailed");
        compensation.onPaymentClosedWithoutCapture(payment);
        return payment;
    }

    public Payment refund(UUID paymentId, UUID customerId, boolean admin, BigDecimal amount,
                          String idempotencyKey) {
        String key = normalizeKey(idempotencyKey);
        BigDecimal requestedAmount = amount == null ? null : normalizeAmount(amount);

        var existing = refunds.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return replayRefund(existing.get(), paymentId, requestedAmount, customerId, admin);
        }

        Payment payment = ownedForUpdate(paymentId, customerId, admin);
        BigDecimal refundAmount = requestedAmount == null ? payment.remainingRefundable() : requestedAmount;
        if (refundAmount.signum() <= 0) {
            throw new InvalidPaymentStateException("Payment cannot be refunded");
        }
        try {
            payment.refund(refundAmount);
        } catch (IllegalStateException ex) {
            throw new InvalidPaymentStateException(ex.getMessage());
        }
        refunds.saveAndFlush(new PaymentRefundOperation(payment.getId(), key, requestedAmount, refundAmount));
        outbox.enqueueCustomerRefund(payment, refundAmount);
        return payment;
    }

    @Transactional(readOnly = true)
    public Payment get(UUID id) {
        return repo.findById(id).orElseThrow(() -> new PaymentNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public Payment getOwned(UUID id, UUID customerId, boolean admin) {
        return owned(id, customerId, admin);
    }

    @Transactional(readOnly = true)
    public List<Payment> list() {
        return repo.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public List<Payment> listVisible(UUID customerId, boolean admin) {
        return admin ? list() : repo.findByCustomerIdOrderByCreatedAtDesc(customerId);
    }

    @Transactional(readOnly = true)
    public List<Payment> byBooking(UUID bookingId) {
        return repo.findByBookingIdOrderByCreatedAtDesc(bookingId);
    }

    @Transactional(readOnly = true)
    public List<Payment> byBookingVisible(UUID bookingId, UUID customerId, boolean admin) {
        return admin
                ? byBooking(bookingId)
                : repo.findByCustomerIdAndBookingIdOrderByCreatedAtDesc(customerId, bookingId);
    }

    private Payment owned(UUID id, UUID customerId, boolean admin) {
        Payment payment = get(id);
        if (!admin && (payment.getCustomerId() == null || !payment.getCustomerId().equals(customerId))) {
            throw new PaymentNotFoundException(id);
        }
        return payment;
    }

    private Payment ownedForUpdate(UUID id, UUID customerId, boolean admin) {
        Payment payment = repo.findByIdForUpdate(id).orElseThrow(() -> new PaymentNotFoundException(id));
        if (!admin && (payment.getCustomerId() == null || !payment.getCustomerId().equals(customerId))) {
            throw new PaymentNotFoundException(id);
        }
        return payment;
    }

    private Payment replayRefund(PaymentRefundOperation operation, UUID paymentId, BigDecimal requestedAmount,
                                 UUID customerId, boolean admin) {
        if (!operation.getPaymentId().equals(paymentId) || !sameRequestedAmount(operation, requestedAmount)) {
            throw new IdempotencyConflictException();
        }
        return owned(paymentId, customerId, admin);
    }

    private static boolean sameRequestedAmount(PaymentRefundOperation operation, BigDecimal requestedAmount) {
        if (operation.getRequestedAmount() == null || requestedAmount == null) {
            return operation.getRequestedAmount() == null && requestedAmount == null;
        }
        return operation.getRequestedAmount().compareTo(requestedAmount) == 0;
    }

    private void requirePayable(BookingSnapshot booking) {
        if (!"PENDING_PAYMENT".equals(booking.status())) {
            throw new BookingNotPayableException("Booking is not awaiting payment");
        }
        if (booking.expiresAt() != null && !booking.expiresAt().isAfter(Instant.now())) {
            throw new BookingNotPayableException("Booking hold has expired");
        }
        if (booking.totalAmount() == null || booking.totalAmount().signum() <= 0) {
            throw new BookingNotPayableException("Booking amount is missing");
        }
        if (booking.currency() == null || !CURRENCY.matcher(booking.currency()).matches()) {
            throw new BookingNotPayableException("Booking currency is missing");
        }
    }

    private void requireSimulation() {
        if (!simulationEnabled) {
            throw new SimulationDisabledException();
        }
    }

    private void transition(Payment payment, Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException ex) {
            throw new InvalidPaymentStateException(ex.getMessage());
        }
    }

    private Payment replayInitiate(Payment existing, UUID customerId, UUID bookingId, String provider) {
        if (!customerId.equals(existing.getCustomerId())
                || !existing.getBookingId().equals(bookingId)
                || !existing.getProvider().equals(provider)) {
            throw new IdempotencyConflictException();
        }
        return existing;
    }

    private String normalizeKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidPaymentException("Idempotency-Key is required");
        }
        String key = idempotencyKey.trim();
        if (key.length() > 255) {
            throw new InvalidPaymentException("Idempotency-Key must be at most 255 characters");
        }
        return key;
    }

    private String normalizeName(String payerName) {
        if (payerName == null || payerName.isBlank()) {
            throw new InvalidPaymentException("Payer name is required");
        }
        String name = payerName.trim();
        if (name.length() > 100) {
            throw new InvalidPaymentException("Payer name must be at most 100 characters");
        }
        if (CARD_RUN.matcher(name).find()) {
            throw new InvalidPaymentException("Card numbers are not accepted");
        }
        return name;
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidPaymentException("Amount must be greater than zero");
        }
        try {
            return amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new InvalidPaymentException("Amount must have at most two decimal places");
        }
    }

    private String normalizeProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            return SIMULATED;
        }
        String value = provider.trim();
        if (!PROVIDER.matcher(value).matches()) {
            throw new InvalidPaymentException("Provider must contain only letters, digits, _ or -");
        }
        return value;
    }
}
