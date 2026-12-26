package com.ticketflow.notificationservice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(
        name = "notification.booking-listener.enabled",
        havingValue = "true"
)
public class BookingConfirmedListener {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(BookingConfirmedListener.class);

    private final ObjectMapper objectMapper;
    private final NotificationRequestRepository requests;

    public BookingConfirmedListener(
            ObjectMapper objectMapper,
            NotificationRequestRepository requests
    ) {
        this.objectMapper = objectMapper;
        this.requests = requests;
    }

    @KafkaListener(
            topics = "${notification.kafka.topics.booking-confirmed:booking.confirmed}",
            groupId = "${notification.kafka.booking-group-id:notification-service-booking}",
            containerFactory = "bookingConfirmedKafkaListenerContainerFactory",
            properties = {
                    "enable.auto.commit=false",
                    "auto.offset.reset=earliest",
                    "key.deserializer=org.apache.kafka.common.serialization.StringDeserializer",
                    "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer"
            }
    )
    public void onBookingConfirmed(
            String message,
            @Header(
                    name = KafkaHeaders.RECEIVED_KEY,
                    required = false
            ) String key
    ) {

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException(
                    "Message BookingConfirmed vide."
            );
        }

        BookingConfirmedEvent event;

        try {
            event = objectMapper.readValue(
                    message, BookingConfirmedEvent.class
            );
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "Message BookingConfirmed invalide."
            );
        }

        if (event == null) {
            throw new IllegalArgumentException(
                    "Message BookingConfirmed invalide."
            );
        }

        if (key == null || !event.aggregateId().toString().equals(key)) {
            throw new IllegalArgumentException(
                    "Cle Kafka BookingConfirmed invalide."
            );
        }

        if (requests.enqueueConfirmation(event)) {
            LOGGER.info(
                    "Demande de notification enregistree, eventId={}",
                    event.eventId()
            );
        }
    }
}
