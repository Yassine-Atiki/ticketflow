package com.ticketflow.ticketservice.kafka;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.service.BookingConfirmedService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class BookingConfirmedConsumer {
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
        service.handle(jsonMapper.readValue(message, BookingConfirmedEvent.class));
    }
}
