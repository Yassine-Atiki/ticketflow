package com.ticketflow.notificationservice;

import java.util.UUID;
import java.time.Clock;
import java.time.Duration;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.ticketflow.notificationservice.NotificationRequestRepository.DeliveryStatus.SENT;
import static com.ticketflow.notificationservice.NotificationRequestRepository.DeliveryStatus.SKIPPED;

public class BookingConfirmationDelivery {

    private final NotificationRequestRepository requests;
    private final BookingConfirmationEmailPreparer preparer;
    private final EmailSender sender;
    private final TransactionTemplate transaction;
    private final TransactionTemplate startTransaction;
    private static final Duration SAFE_RETRY_WINDOW = Duration.ofHours(23);
    private final Clock clock;
    private final Duration retryDelay;
    private final int maxAttempts;

    public BookingConfirmationDelivery(
            NotificationRequestRepository requests,
            BookingConfirmationEmailPreparer preparer,
            EmailSender sender,
            PlatformTransactionManager transactionManager
    ) {
        this(requests, preparer, sender, transactionManager, Clock.systemUTC(), Duration.ofSeconds(30), 3);
    }

    BookingConfirmationDelivery(NotificationRequestRepository requests, BookingConfirmationEmailPreparer preparer,
                                EmailSender sender, PlatformTransactionManager transactionManager,
                                Clock clock, Duration retryDelay, int maxAttempts) {
        if (maxAttempts < 1 || retryDelay.isNegative()) throw new IllegalArgumentException("Invalid retry policy");
        this.requests = requests;
        this.preparer = preparer;
        this.sender = sender;
        this.transaction = new TransactionTemplate(transactionManager);
        this.startTransaction = new TransactionTemplate(transactionManager);
        this.startTransaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.retryDelay = retryDelay;
        this.maxAttempts = maxAttempts;
    }

    public void deliver(UUID eventId) {
        // Commit the marker before any external action, even if the next transaction crashes.
        startTransaction.executeWithoutResult(status -> requests.markDeliveryStarted(eventId, clock.instant()));
        RuntimeException failure = transaction.execute(status -> {
            var pending = requests.lockPendingEmail(eventId, clock.instant());
            if (pending.isEmpty()) return null;
            var request = pending.orElseThrow();
            if (!clock.instant().isBefore(request.firstDeliveryStartedAt().plus(SAFE_RETRY_WINDOW))) {
                requests.requireManualReview(eventId);
                return new IllegalStateException("Delivery retry window expired; manual review required");
            }
            boolean skipped;
            try {
                var email = preparer.prepare(request.bookingId(), request.customerId());
                skipped = email.isEmpty();
                if (!skipped) {
                    if (!clock.instant().isBefore(request.firstDeliveryStartedAt().plus(SAFE_RETRY_WINDOW))) {
                        requests.requireManualReview(eventId);
                        return new IllegalStateException("Delivery retry window expired; manual review required");
                    }
                    sender.send(eventId, email.orElseThrow());
                }
            } catch (UnknownRecipientException unknownRecipient) {
                // 404 from Customer Service: no retry can ever produce a recipient.
                requests.finish(eventId, SKIPPED);
                return null;
            } catch (RuntimeException exception) {
                int attempts = request.attemptCount() + 1;
                requests.recordFailure(eventId, attempts, clock.instant().plus(retryDelay), attempts >= maxAttempts);
                return exception;
            }
            requests.finish(eventId, skipped ? SKIPPED : SENT);
            return null;
        });
        if (failure != null) throw failure;
    }

    @FunctionalInterface
    public interface EmailSender {
        // The adapter must deduplicate repeated sends with the same event ID.
        void send(UUID eventId, BookingConfirmationEmailPreparer.ConfirmationEmail email);
    }
}
