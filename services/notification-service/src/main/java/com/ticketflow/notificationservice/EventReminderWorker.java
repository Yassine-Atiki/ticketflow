package com.ticketflow.notificationservice;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Processes only reminders whose current booking, event and recipient can be verified. */
final class EventReminderWorker {
    private final EventReminderRepository repository;
    private final ContextLookup lookup;
    private final BookingConfirmationDelivery.EmailSender sender;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate startTransaction;
    private final EventReminderPlanner planner = new EventReminderPlanner();

    EventReminderWorker(EventReminderRepository repository, ContextLookup lookup,
                        BookingConfirmationDelivery.EmailSender sender, Clock clock, PlatformTransactionManager manager) {
        this.repository = repository;
        this.lookup = lookup;
        this.sender = sender;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
        this.startTransaction = new TransactionTemplate(manager);
        startTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${notification.reminders.poll-delay-ms:5000}")
    public void processDue() {
        repository.expire(clock.instant());
        for (var reminder : repository.findDue(clock.instant(), 50)) {
            startTransaction.executeWithoutResult(tx -> repository.markStarted(reminder, clock.instant()));
            transaction.executeWithoutResult(tx -> repository.lockDue(reminder, clock.instant()).ifPresent(pending -> {
                if (!clock.instant().isBefore(pending.firstStartedAt().plus(Duration.ofHours(23)))) {
                    repository.finish(reminder, "REVIEW_REQUIRED", pending.attempts(), null);
                    return;
                }
                int attempts = pending.attempts() + 1;
                String status;
                try {
                    var context = lookup.resolve(reminder);
                    if (!planner.canDeliver(reminder, context.booking(), context.event(), context.remindersEnabled(), clock.instant())) {
                        status = "SKIPPED";
                    } else if (!clock.instant().isBefore(pending.firstStartedAt().plus(Duration.ofHours(23)))) {
                        status = "REVIEW_REQUIRED";
                    } else {
                        if (context.email() == null || context.email().isBlank()) throw new IllegalStateException("Missing recipient");
                        var key = UUID.nameUUIDFromBytes(("event-reminder/" + reminder.bookingId() + "/" + reminder.eventStart()).getBytes(StandardCharsets.UTF_8));
                        sender.send(key, new BookingConfirmationEmailPreparer.ConfirmationEmail(context.email(),
                                "Rappel TicketFlow", "Votre événement commence le " + reminder.eventStart() + "."));
                        status = "SENT";
                    }
} catch (EventReminderContextLookup.NotEligibleException failure) {

    repository.finish(reminder, "SKIPPED", attempts, null);
    return;

} catch (EventReminderContextLookup.EventDateChangedException failure) {

    repository.finish(reminder, "REVIEW_REQUIRED", attempts, null);
    return;
                } catch (RuntimeException failure) {
                    repository.finish(reminder, attempts >= 3 ? "FAILED" : "SCHEDULED", attempts,
                            attempts >= 3 ? null : clock.instant().plusSeconds(30));
                    return;
                }
                repository.finish(reminder, status, attempts, null);
            }));
        }
    }

    @FunctionalInterface
    interface ContextLookup {
        Context resolve(EventReminderPlanner.Reminder reminder);
    }

    record Context(EventReminderPlanner.BookingSnapshot booking, EventReminderPlanner.EventSnapshot event,
                   String email, boolean remindersEnabled) {}
}
