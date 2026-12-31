package com.ticketflow.notificationservice;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

class BookingConfirmationWorker {
    private static final Logger LOGGER = LoggerFactory.getLogger(BookingConfirmationWorker.class);
    private final NotificationRequestRepository requests;
    private final BookingConfirmationDelivery delivery;
    private final Clock clock;

    BookingConfirmationWorker(NotificationRequestRepository requests, BookingConfirmationDelivery delivery, Clock clock) {
        this.requests = requests;
        this.delivery = delivery;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${notification.delivery.poll-delay-ms:5000}")
    public void processPending() {
        for (var eventId : requests.dueEmails(clock.instant(), 50)) {
            try {
                delivery.deliver(eventId);
            } catch (RuntimeException failure) {
                LOGGER.warn("Notification delivery failed, eventId={}", eventId);
            }
        }
    }
}
