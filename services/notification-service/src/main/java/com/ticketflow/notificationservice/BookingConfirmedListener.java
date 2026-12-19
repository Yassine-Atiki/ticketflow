package com.ticketflow.notificationservice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "notification.booking-listener.enabled", havingValue = "true")
public class BookingConfirmedListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(BookingConfirmedListener.class);

    private final ObjectMapper objectMapper;
    private final NotificationRequestRepository requests;

    public BookingConfirmedListener(ObjectMapper objectMapper, NotificationRequestRepository requests) {
        this.objectMapper = objectMapper;
        this.requests = requests;
    }

    @Bean
    CommonErrorHandler notificationKafkaErrorHandler() {
        return new CommonContainerStoppingErrorHandler();
    }

    @KafkaListener(
            topics = "${notification.kafka.topics.booking-confirmed:booking.confirmed}",
            groupId = "${notification.kafka.booking-group-id:notification-service-booking}",
            properties = {
                    "enable.auto.commit=false",
                    "auto.offset.reset=earliest",
                    "key.deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                    "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer"
            }
    )
    public void onBookingConfirmed(String message) {
        if (message == null || message.isBlank()) {
            LOGGER.warn("Message BookingConfirmed vide.");
            return;
        }

        BookingConfirmedEvent event;
        try {
            event = objectMapper.readValue(message, BookingConfirmedEvent.class);
        } catch (JacksonException exception) {
            LOGGER.warn("Message BookingConfirmed invalide.");
            return;
        }

        if (event == null) {
            LOGGER.warn("Message BookingConfirmed invalide.");
            return;
        }

        if (requests.enqueueConfirmation(event)) {
            LOGGER.info("Demande de notification enregistrée, eventId={}", event.eventId());
        }
    }
}
