package com.ticketflow.notificationservice;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class EventReminderPlanningWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(EventReminderPlanningWorker.class);

    private static final Duration LEAD_TIME = Duration.ofHours(24);

    private final NotificationRequestRepository requests;
    private final EventReminderRepository reminders;
    private final BookingNotificationLookup bookings;
    private final EventNotificationLookup events;
    private final Clock clock;
    private final TransactionTemplate transaction;

    private final EventReminderPlanner planner =
            new EventReminderPlanner();

    EventReminderPlanningWorker(
            NotificationRequestRepository requests,
            EventReminderRepository reminders,
            BookingNotificationLookup bookings,
            EventNotificationLookup events,
            Clock clock,
            PlatformTransactionManager manager
    ) {
        this.requests = requests;
        this.reminders = reminders;
        this.bookings = bookings;
        this.events = events;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
    }

    @Scheduled(
        fixedDelayString =
            "${notification.reminders.planning.poll-delay-ms:5000}"
    )
    public void processPending() {

        for (UUID requestId :
                requests.dueReminderPlans(clock.instant(), 50)) {

            try {
                transaction.executeWithoutResult(tx ->
                        requests.lockReminderPlan(
                                requestId,
                                clock.instant()
                        ).ifPresent(plan ->
                                process(requestId, plan)
                        )
                );
            } catch (RuntimeException failure) {

                LOGGER.warn(
                        "Reminder planning transaction failed, eventId={}",
                        requestId
                );
            }
        }
    }

    private void process(
            UUID requestId,
            NotificationRequestRepository.ReminderPlan request
    ) {

        int attempts = request.attempts() + 1;

        Optional<EventReminderPlanner.Reminder> reminder;

        try {
            reminder = prepareReminder(request);

        } catch (RuntimeException failure) {

            boolean exhausted = attempts >= 3;

            requests.finishReminderPlan(
                    requestId,
                    exhausted
                            ? NotificationRequestRepository.ReminderPlanStatus.FAILED
                            : NotificationRequestRepository.ReminderPlanStatus.PENDING,
                    attempts,
                    exhausted
                            ? null
                            : clock.instant().plusSeconds(30)
            );

            LOGGER.warn(
                    "Reminder planning lookup failed, eventId={}",
                    requestId
            );

            return;
        }

        if (reminder.isEmpty()) {

            requests.finishReminderPlan(
                    requestId,
                    NotificationRequestRepository.ReminderPlanStatus.SKIPPED,
                    attempts,
                    null
            );

            return;
        }

        // La contrainte unique empêche les rappels en double.
        reminders.schedule(reminder.get());

        requests.finishReminderPlan(
                requestId,
                NotificationRequestRepository.ReminderPlanStatus.PLANNED,
                attempts,
                null
        );
    }

    private Optional<EventReminderPlanner.Reminder> prepareReminder(
            NotificationRequestRepository.ReminderPlan request
    ) {

        var bookingResult = bookings.findSnapshot(request.bookingId());

        if (bookingResult.isEmpty()) {
            return Optional.empty();
        }

        var booking = bookingResult.get();

        if (!request.bookingId().equals(booking.bookingId())
                || !request.customerId().equals(booking.customerId())) {

            throw new IllegalStateException(
                    "Booking snapshot identity mismatch"
            );
        }

        if (!"CONFIRMED".equals(booking.status())) {
            return Optional.empty();
        }

        var eventResult = events.findSnapshot(booking.eventId());

        if (eventResult.isEmpty()) {
            return Optional.empty();
        }

        var event = eventResult.get();

        return planner.plan(
                new EventReminderPlanner.BookingSnapshot(
                        booking.bookingId(),
                        booking.customerId(),
                        booking.eventId(),
                        booking.status()
                ),
                new EventReminderPlanner.EventSnapshot(
                        event.eventId(),
                        event.startDate(),
                        event.status()
                ),
                request.confirmedAt(),
                clock.instant(),
                LEAD_TIME
        );
    }
}