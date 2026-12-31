package com.ticketflow.notificationservice;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class EventChangeNoticeWorker {
    private final EventChangeNoticeRepository repository;
    private final ContextLookup lookup;
    private final BookingConfirmationDelivery.EmailSender sender;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate startTransaction;

    EventChangeNoticeWorker(EventChangeNoticeRepository repository, ContextLookup lookup,
                            BookingConfirmationDelivery.EmailSender sender, Clock clock, PlatformTransactionManager manager) {
        this.repository = repository;
        this.lookup = lookup;
        this.sender = sender;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
        this.startTransaction = new TransactionTemplate(manager);
        startTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${notification.changes.poll-delay-ms:5000}")
    public void processDue() {
        for (var key : repository.findDue(clock.instant())) {
            startTransaction.executeWithoutResult(tx -> repository.markStarted(key, clock.instant()));
            transaction.executeWithoutResult(tx -> repository.lockDue(key, clock.instant()).ifPresent(pending -> {
                if (windowExpired(pending)) {
                    repository.finish(key, "REVIEW_REQUIRED", pending.attempts(), clock.instant());
                    return;
                }
                int attempts = pending.attempts() + 1;
                String result;
                try {
                    var recipient = lookup.resolve(key.changeId(), key.bookingId(), pending.customerId(), pending.eventId());
                    if (!recipient.changesEnabled() || !recipient.stillApplicable()) result = "SKIPPED";
                    else if (windowExpired(pending)) result = "REVIEW_REQUIRED";
                    else {
                        if (recipient.email() == null || recipient.email().isBlank()) throw new IllegalStateException("Missing recipient");
                        UUID deliveryId = UUID.nameUUIDFromBytes(("event-change/" + key.changeId() + "/" + key.bookingId()).getBytes(StandardCharsets.UTF_8));
                        sender.send(deliveryId, new BookingConfirmationEmailPreparer.ConfirmationEmail(recipient.email(), pending.subject(), pending.body()));
                        result = "SENT";
                    }
                } catch (RuntimeException failure) {
                    repository.finish(key, attempts >= 3 ? "FAILED" : "PENDING", attempts, clock.instant().plusSeconds(30));
                    return;
                }
                repository.finish(key, result, attempts, clock.instant());
            }));
        }
    }

    private boolean windowExpired(EventChangeNoticeRepository.Pending pending) {
        return !clock.instant().isBefore(pending.firstStartedAt().plus(Duration.ofHours(23)));
    }

    @FunctionalInterface
    interface ContextLookup {
        // Recheck recipient preferences and whether the authoritative change remains applicable.
        Recipient resolve(UUID changeId, UUID bookingId, UUID customerId, UUID eventId);
    }

    record Recipient(String email, boolean changesEnabled, boolean stillApplicable) {}
}
