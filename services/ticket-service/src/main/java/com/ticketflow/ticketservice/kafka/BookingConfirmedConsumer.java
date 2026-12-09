package com.ticketflow.ticketservice.kafka;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.service.BookingConfirmedService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class BookingConfirmedConsumer {
    private static final Logger log =
            LoggerFactory.getLogger(BookingConfirmedConsumer.class);
    private final JsonMapper jsonMapper;
    private final BookingConfirmedService service;

    public BookingConfirmedConsumer(JsonMapper jsonMapper, BookingConfirmedService service) {
        this.jsonMapper = jsonMapper;
        this.service = service;
    }

    @KafkaListener(topics = "${ticket.kafka.booking-confirmed-topic:booking.confirmed}",
            groupId = "${spring.kafka.consumer.group-id:ticket-service}",
            properties = {"auto.offset.reset=earliest", "enable.auto.commit=false"},
            autoStartup = "${ticket.kafka.enabled:true}")

    public void receive(String message) {
        BookingConfirmedEvent event =
                jsonMapper.readValue(message, BookingConfirmedEvent.class);

        service.handle(event);

        log.info("BookingConfirmed traité : bookingId={}, eventId={}",
                event.payload().bookingId(), event.eventId());
    }
}
